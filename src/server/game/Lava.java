/*
    THE FLOOR IS LAVA
    The game, finally. Written by Kane Templeton, 2026.

    A game runs in rounds. Each round some tiles bubble for a moment, go quiet
    and look like any other tile, and then turn to lava, killing anyone standing
    on them. Survive the round and the next one has more lava. The game ends
    when everyone is dead. Players who log in during a game spectate until it
    ends; then everyone online plays the next one.

    There are six worlds (Worlds.java), each with something else trying to
    kill you (Hazards.java). Alone, you pick the world and play for its world
    record. With others, the lobby votes on the world (a tie is settled at
    random among the tied worlds, and no votes at all means any world), the last one standing
    wins, and you can shove each other the whole game (World.java).

    In the city, every round's lava also fills one whole block of sidewalk,
    a different one each time, so nobody can sit out the game on one patch
    of pavement away from the cars. In Pac-Man, the whole ghost house turns
    to lava every round, and when Pac-Man clears the maze the round starts
    over with everyone back in the house. In Chaos there's more lava, and
    less warning.

    Everything here runs on the server thread (NIOServer calls tick() from its
    loop, and packets arrive on the same thread), so there is nothing to lock.

    Packets:
        client -> server
            PICK  <id> <1-8>                    the solo player picks a world. In the multiplayer
                                                lobby, it's your vote for the next world (0 takes it back).
        server -> client
            PHASE <id> <phase> <round> <ms left> <alive> <playing>
                  phase: IDLE, PICK (waiting for the solo player to pick a world),
                  LOBBY (next game counting down), READY, BUBBLE, CALM, LAVA, OVER
            TILES <id> BUBBLE|LAVA|NONE <x,y;x,y;...>
            ALIVE <id> <player id> 1|0 [cause]  1 = playing, 0 = dead or spectating.
                  cause, when someone dies: LAVA, RIVER, ERUPTION, SNAKE, ALIEN, LASER, CRATER, UFO,
                  BOSS (sliced by the Overlord), SLAM (the Overlord's ground slam), CAR, THIRST (the desert),
                  MUGGER (the city), PACMAN, ENTITY, DOPPEL (Chaos), LEFT
            OVER  <id> <headline>|<record line>|<1 if you just set the world record>
            RECORDS <id> <world>,<solo rounds>,<holder>,<multiplayer rounds>,<holders>;...   all six worlds'
                  records and who holds them (holders joined with /, "-" for nobody yet). Sent when
                  a world is to be picked or voted on, and to anyone who logs in.
 */
package server.game;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Random;

import server.Main;
import server.Packet;
import server.game.entity.player.Player;
import server.util.FileHandler;

public class Lava {
    final Room room;

    Lava(Room room) {
        this.room = room;
    }


    public enum Phase { IDLE, PICK, WAIT, LOBBY, READY, BUBBLE, CALM, LAVA, OVER }

    public static final long LOBBY_MS = 3000;      // countdown once everyone in the multiplayer lobby is ready
    public static final long SOLO_LOBBY_MS = 3000; // after the solo player picks a world
    public static final long OVER_MS = 8000;       // results on screen
    public static final long LAVA_MS = 1600;       // how long the lava stays hot
    public static final int FIRST_ROUND = Integer.getInteger("lava.firstRound", 1);       // for testing: start games later
    public static final int MAX_TILES = Integer.getInteger("lava.maxTiles", Integer.MAX_VALUE);   // for testing: less lava

    private Phase phase = Phase.IDLE;
    private long phaseEnds;
    private int round;
    private int playing;                    // players the game started with
    private int picked = -1;                // the world the solo player picked
    private List<int[]> tiles = new ArrayList<>();
    private boolean[][] hot = new boolean[World.HEIGHT][World.WIDTH];
    private final List<Player> diedThisRound = new ArrayList<>();
    private String lastOver;                // the results as a latecomer sees them
    private final Random random = new Random();

    // ------------------------------------------------------------ the clock

    /* tick(now): called by the server loop several times a second */
    public void tick(long now) {
        room.world.tick(now);
        room.hazards.tick(now);
        List<Player> online = room.players();
        if (phase == Phase.IDLE) {
            if (!online.isEmpty())
                waitForGame();
            return;
        }
        if (phase == Phase.PICK || phase == Phase.WAIT) {
            if (online.isEmpty()) setPhase(Phase.IDLE, 0);
            else if (phase == Phase.WAIT && allReady()) setPhase(Phase.LOBBY, LOBBY_MS);
            return;
        }
        if (phase == Phase.LOBBY && !room.solo && !allReady()) {   // someone unreadied, or a new player came in
            setPhase(online.isEmpty() ? Phase.IDLE : Phase.WAIT, 0);
            return;
        }
        if (now < phaseEnds)
            return;
        switch (phase) {
            case LOBBY:
                if (online.isEmpty()) setPhase(Phase.IDLE, 0);
                else startGame(room.solo ? online : contestants());
                break;
            case READY:
                sendAll(Packet.TILES, "BUBBLE " + list(tiles));
                setPhase(Phase.BUBBLE, (long) (pace() * Math.max(1200, 3000 - 120L * (round - 1))));
                break;
            case BUBBLE:
                sendAll(Packet.TILES, "NONE");
                setPhase(Phase.CALM, (long) (pace() * Math.max(1000, 2600 - 100L * (round - 1))));
                break;
            case CALM:
                for (int[] t : tiles)
                    hot[t[1]][t[0]] = true;
                sendAll(Packet.TILES, "LAVA " + list(tiles));
                setPhase(Phase.LAVA, LAVA_MS);
                for (Player p : online)
                    if (playingNow(p) && hot[p.getY()][p.getX()] && !room.hazards.lifted(p))
                        kill(p, " fell into the lava!", "LAVA");
                break;
            case LAVA:
                cool();
                sendAll(Packet.TILES, "NONE");
                for (Player p : online)
                    if (p.alive && p.inGame)
                        p.roundsSurvived = round;
                nextRound();
                break;
            case OVER:
                cool();
                sendAll(Packet.TILES, "NONE");
                for (Player p : online) {
                    p.alive = true;    // between games nobody is a ghost but those who chose to watch
                    p.ready = false;
                    p.vote = -1;
                    if (p.autoSpectate)
                        p.spectating = p.autoSpectate = false;   // they came in during that game: now they can play
                }
                phase = Phase.IDLE;
                room.world.unstack();   // anyone sharing a tile gets moved apart
                for (Player p : online)
                    sendAll(Packet.ALIVE, p.getGameID() + " 1");
                if (online.isEmpty()) setPhase(Phase.IDLE, 0);
                else waitForGame();
                room.roster();
                break;
            default:
        }
    }

    /* between games: alone, you pick a world; in the multiplayer lobby, everyone gets ready */
    private void waitForGame() {
        picked = -1;
        sendAll(Packet.RECORDS, recordsLine());
        if (room.solo) {
            setPhase(Phase.PICK, 0);
            room.message("Pick a world to play in.");
        } else {
            setPhase(Phase.WAIT, 0);
            room.message("Vote for a world, and click Ready when you're ready to play. The game starts when everyone is.");
        }
    }

    /* the players in the multiplayer lobby who aren't just watching */
    private List<Player> contestants() {
        List<Player> c = new ArrayList<>();
        for (Player p : room.players())
            if (!p.spectating)
                c.add(p);
        return c;
    }

    /* at least two players, and every one of them ready */
    private boolean allReady() {
        List<Player> c = contestants();
        if (c.size() < 2)
            return false;
        for (Player p : c)
            if (!p.ready)
                return false;
        return true;
    }

    /* READY: in the lobby, before the game starts */
    public void ready(Player P, boolean on) {
        if (room.solo || P.spectating || !(phase == Phase.WAIT || phase == Phase.LOBBY))
            return;
        P.ready = on;
        room.roster();
    }

    /* SPECTATE: watch instead of play (no need to be ready), or change your mind */
    public void spectate(Player P, boolean on) {
        if (room.solo || !(phase == Phase.WAIT || phase == Phase.LOBBY || phase == Phase.IDLE) || P.spectating == on)
            return;
        P.spectating = on;
        P.autoSpectate = false;
        P.ready = false;
        P.vote = -1;   // only players vote
        if (!on)
            room.world.unstack();   // solid again: off anyone they were standing on
        room.message(P.getName() + (on ? " is spectating." : " is playing."));
        room.roster();
    }

    /* PICK n (1 to 8): alone, the world you'll play; in the multiplayer lobby, your vote (0 takes it back) */
    public void pick(Player P, String n) {
        int w;
        try {
            w = Integer.parseInt(n.trim()) - 1;
        } catch (NumberFormatException e) {
            return;
        }
        if (!room.solo) {
            vote(P, w);
            return;
        }
        if (w < 0 || w >= Worlds.COUNT || !room.solo || !(phase == Phase.PICK || phase == Phase.LOBBY && picked >= 0))
            return;
        picked = w;
        if (w != room.world.current())
            room.world.setWorld(w);
        setPhase(Phase.LOBBY, SOLO_LOBBY_MS);
    }

    /* a vote in the multiplayer lobby: any time before the game starts, ready or not */
    private void vote(Player P, int w) {
        if (w < -1 || w >= Worlds.COUNT || P.spectating || !(phase == Phase.WAIT || phase == Phase.LOBBY) || P.vote == w)
            return;
        P.vote = w;
        if (w >= 0)
            room.message(P.getName() + " votes for the " + Worlds.NAMES[w] + ".");
        room.roster();
    }

    /* the players' votes decide the world: the most votes wins, a tie is settled at random among the tied
       worlds, and if nobody voted it's any world */
    private int voted(List<Player> online) {
        int[] count = new int[Worlds.COUNT];
        int most = 0;
        for (Player p : online)
            if (p.vote >= 0)
                most = Math.max(most, ++count[p.vote]);
        if (most == 0) {
            int w = random.nextInt(Worlds.COUNT);
            room.message("Nobody voted, so it's the " + Worlds.NAMES[w] + ".");
            return w;
        }
        List<Integer> tied = new ArrayList<>();
        StringBuilder tally = new StringBuilder();
        for (int w = 0; w < Worlds.COUNT; w++) {
            if (count[w] == most)
                tied.add(w);
            if (count[w] > 0)
                tally.append(tally.length() == 0 ? "" : ", ").append(Worlds.NAMES[w]).append(' ').append(count[w]);
        }
        int w = tied.get(random.nextInt(tied.size()));
        room.message("Votes: " + tally + ". " + (tied.size() > 1 ? "A tie, settled at random: the " + Worlds.NAMES[w] + "." : "The " + Worlds.NAMES[w] + " wins."));
        return w;
    }

    private void startGame(List<Player> online) {
        int w = room.solo ? (picked >= 0 ? picked : random.nextInt(Worlds.COUNT)) : voted(online);
        picked = -1;
        if (w != room.world.current())
            room.world.setWorld(w);
        playing = online.size();
        round = FIRST_ROUND - 1;
        for (Player p : room.players())
            if (p.spectating) {
                p.alive = false;    // watching: a ghost
                sendAll(Packet.ALIVE, p.getGameID() + " 0");
            }
        for (Player p : online) {
            p.alive = true;
            p.inGame = true;
            p.roundsSurvived = 0;
            sendAll(Packet.ALIVE, p.getGameID() + " 1");
        }
        room.world.unstack();
        room.hazards.gameStarted(System.currentTimeMillis());
        if (!room.solo)
            Rooms.menus();   // the menu shows whether the multiplayer game is on
        room.message(playing == 1 ? "The floor is lava! Good luck." : "The floor is lava! " + playing + " players. Last one standing wins. Walk into a player to shove them; walk back into them to hold your ground.");
        nextRound();
    }

    private void nextRound() {
        round++;
        diedThisRound.clear();
        room.hazards.roundStarted(round);   // a volcano's old lava hardens, old stone crumbles
        tiles = pickTiles();
        setPhase(Phase.READY, round == 1 ? 3000 : 1600);
    }

    /* Chaos gives less warning */
    private double pace() {
        return room.world.current() == Worlds.CHAOS ? 0.7 : 1;
    }

    /** Pac-Man cleared the maze: this round starts over (everyone is back in the ghost house) */
    public void restartRound() {
        if (!running())
            return;
        cool();
        sendAll(Packet.TILES, "NONE");
        tiles = pickTiles();
        setPhase(Phase.READY, 3000);
    }

    /** how many players the game started with */
    public int playing() { return playing; }

    private void setPhase(Phase p, long ms) {
        phase = p;
        phaseEnds = System.currentTimeMillis() + ms;
        sendAll(Packet.PHASE, phaseLine(ms));
    }

    private String phaseLine(long ms) {
        return phase + " " + round + " " + Math.max(0, ms) + " " + aliveCount() + " " + playing;
    }

    private void cool() {
        hot = new boolean[World.HEIGHT][World.WIDTH];
    }

    // ------------------------------------------------------------ what the rest of the server asks

    /** a game is being played right now */
    public boolean running() {
        return phase == Phase.READY || phase == Phase.BUBBLE || phase == Phase.CALM || phase == Phase.LAVA;
    }

    /** this player is in the game being played, and alive */
    public boolean playingNow(Player P) {
        return running() && P.alive && P.inGame;
    }

    /** dead or spectating: walks through everyone, and nothing can hurt them */
    public boolean ghost(Player P) {
        return P.spectating || (running() || phase == Phase.OVER) && !(P.alive && P.inGame);
    }

    /** in a game, players can shove each other */
    public boolean pushing() {
        return running();
    }

    public int round() { return round; }

    /** lava on this tile right now: the game's, or a volcano's */
    public boolean hotAt(int x, int y) {
        return (phase == Phase.LAVA && x >= 0 && y >= 0 && x < World.WIDTH && y < World.HEIGHT && hot[y][x]) || room.hazards.hotAt(x, y);
    }

    // ------------------------------------------------------------ the lava

    /* more tiles every round, and more of them near the players, so standing still never works for long.
       only ground someone could be standing on: walkable, not already lava, reachable from the spawn */
    private List<int[]> pickTiles() {
        List<int[]> floor = room.world.ground(room.world.spawnX(), room.world.spawnY());
        int want = Math.min(Math.min(4 + 4 * round, (int) (floor.size() * 0.7)), MAX_TILES);
        if (room.world.current() == Worlds.CHAOS)        // Chaos: half as much lava again
            want = Math.min(Math.min(6 + 6 * round, (int) (floor.size() * 0.75)), MAX_TILES);
        if (room.world.current() == Worlds.PACMAN) {     // Pac-Man: the ghost house, every time
            List<int[]> house = room.world.houseTiles();
            for (int y = 0; y < World.HEIGHT; y++)
                for (int x = 0; x < World.WIDTH; x++)
                    if (room.world.tile(x, y) == '-')
                        house.add(new int[]{x, y});
            for (int[] b : house)
                floor.removeIf(t -> t[0] == b[0] && t[1] == b[1]);
            List<int[]> picked = new ArrayList<>(house);
            pickFrom(floor, picked, want);
            return picked;
        }
        List<int[]> block = room.world.current() == Worlds.CITY ? sidewalkBlock() : new ArrayList<>();
        for (int[] b : block)                        // the city: that whole block of sidewalk, on top of the usual lava
            floor.removeIf(t -> t[0] == b[0] && t[1] == b[1]);
        List<int[]> picked = new ArrayList<>();
        pickFrom(floor, picked, want);
        picked.addAll(block);
        return picked;
    }

    /* add up to "want" tiles from floor to picked, more likely near the players */
    private void pickFrom(List<int[]> floor, List<int[]> picked, int want) {
        List<Player> alive = new ArrayList<>();
        for (Player p : room.players())
            if (p.alive && p.inGame)
                alive.add(p);
        int goal = picked.size() + want;
        while (picked.size() < goal && !floor.isEmpty()) {
            double total = 0;
            double[] w = new double[floor.size()];
            for (int i = 0; i < w.length; i++) {
                w[i] = 1;
                for (Player p : alive)
                    if (Math.abs(p.getX() - floor.get(i)[0]) <= 2 && Math.abs(p.getY() - floor.get(i)[1]) <= 2)
                        w[i] = 4;
                total += w[i];
            }
            double r = random.nextDouble() * total;
            int i = 0;
            while (i < w.length - 1 && (r -= w[i]) > 0)
                i++;
            picked.add(floor.remove(i));
        }
    }

    private int lastBlock = -1;

    /* the city: one block of sidewalk (pavement between the roads, the buildings and the edge), all of it,
       a different block from last round's */
    private List<int[]> sidewalkBlock() {
        List<List<int[]>> blocks = new ArrayList<>();
        boolean[][] seen = new boolean[World.HEIGHT][World.WIDTH];
        for (int y = 0; y < World.HEIGHT; y++)
            for (int x = 0; x < World.WIDTH; x++) {
                if (seen[y][x] || room.world.tile(x, y) != '.')
                    continue;
                List<int[]> b = new ArrayList<>();
                java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
                q.add(new int[]{x, y});
                seen[y][x] = true;
                while (!q.isEmpty()) {
                    int[] t = q.poll();
                    b.add(t);
                    for (char d : "NSEW".toCharArray()) {
                        int[] v = World.delta(d);
                        int nx = t[0] + v[0], ny = t[1] + v[1];
                        if (room.world.tile(nx, ny) == '.' && !seen[ny][nx]) {
                            seen[ny][nx] = true;
                            q.add(new int[]{nx, ny});
                        }
                    }
                }
                blocks.add(b);
            }
        if (blocks.isEmpty())
            return new ArrayList<>();
        int pick = random.nextInt(blocks.size());
        if (pick == lastBlock && blocks.size() > 1)
            pick = (pick + 1 + random.nextInt(blocks.size() - 1)) % blocks.size();
        lastBlock = pick;
        List<int[]> out = new ArrayList<>();
        for (int[] t : blocks.get(pick))
            if (room.world.safe(t[0], t[1]))
                out.add(t);
        return out;
    }

    void kill(Player p, String how, String cause) {
        if (!p.alive)
            return;
        p.alive = false;
        p.slideDir = 0;
        room.hazards.died(p);   // a UFO beaming them up lets go, and their blaster is gone
        p.roundsSurvived = round - 1;
        diedThisRound.add(p);
        sendAll(Packet.ALIVE, p.getGameID() + " 0 " + cause);
        room.message(p.getName() + how);
        if (aliveCount() == 0)
            gameOver();
        else
            sendAll(Packet.PHASE, phaseLine(phaseEnds - System.currentTimeMillis()));
    }

    // ------------------------------------------------------------ hooks from World

    /* a player is logging in: in a game already running they spectate */
    public void prepare(Player P) {
        boolean on = running() || phase == Phase.OVER;
        P.alive = !on;
        P.inGame = false;
        P.ready = false;
        P.spectating = P.autoSpectate = on;   // a game is on: you watch it
    }

    /* ...and is now on the map: show them the game as it stands */
    public void joined(Player P) {
        int me = P.getServerID();
        Main.server.clientHandler.sendMessage(me, Packet.RECORDS, recordsLine());
        Main.server.clientHandler.sendMessage(me, Packet.PHASE, phaseLine(phaseEnds - System.currentTimeMillis()));
        if (phase == Phase.BUBBLE)
            Main.server.clientHandler.sendMessage(me, Packet.TILES, "BUBBLE " + list(tiles));
        if (phase == Phase.LAVA)
            Main.server.clientHandler.sendMessage(me, Packet.TILES, "LAVA " + list(tiles));
        for (Player other : room.players())
            if (other != P)
                Main.server.clientHandler.sendMessage(me, Packet.ALIVE, other.getGameID() + " " + (other.alive ? 1 : 0));
        sendAll(Packet.ALIVE, P.getGameID() + " " + (P.alive ? 1 : 0));
        if (phase == Phase.OVER && lastOver != null) {
            Main.server.clientHandler.sendMessage(me, Packet.OVER, lastOver);
            Main.server.clientHandler.sendText(me, "A game just ended. The next one starts soon.");
        } else if (running())
            Main.server.clientHandler.sendText(me, "A game is on. You're spectating until it ends.");
        else
            Main.server.clientHandler.sendText(me, "World " + (room.world.current() + 1) + ": " + room.world.name() + ". " + Worlds.BLURB[room.world.current()]);
    }

    /* a living player stepped, slid or was shoved onto a tile */
    public void arrived(Player P) {
        if (!playingNow(P))
            return;
        int x = P.getX(), y = P.getY();
        if (phase == Phase.LAVA && hot[y][x])
            kill(P, " walked into the lava!", "LAVA");
        else if (room.world.tile(x, y) == 'L')
            kill(P, " walked into a river of lava!", "RIVER");
        else if (room.world.crater(x, y))
            kill(P, " fell into a crater!", "CRATER");
        else
            room.hazards.arrived(P);
    }

    /* a player logged out or dropped: leaving a game counts as losing it */
    public void left(Player P) {
        if (playingNow(P))
            kill(P, " left the game.", "LEFT");
        P.alive = false;
    }

    // ------------------------------------------------------------ the end

    private void gameOver() {
        int rounds = round - 1;
        int w = room.world.current();
        String world = Worlds.NAMES[w];
        List<Player> online = room.players();
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < diedThisRound.size(); i++)
            names.append(i == 0 ? "" : (i == diedThisRound.size() - 1 ? " & " : ", ")).append(diedThisRound.get(i).getName());
        String rr = rounds + (rounds == 1 ? " round" : " rounds");
        String[][] all = loadRecords();
        String[] rec = all[w];
        String date = new SimpleDateFormat("yyyy-MM-dd").format(new Date());

        if (room.solo) {
            Player solo = diedThisRound.get(0);
            int best = Integer.parseInt(rec[0]);
            boolean beat = rounds > best;
            if (beat) {
                rec[0] = "" + rounds;
                rec[1] = solo.getName();
                rec[2] = date;
                saveRecords(all);
            }
            String record = world + " world record: " + rec[0] + (rec[0].equals("1") ? " round" : " rounds") + (rec[1].equals("-") ? "" : " by " + rec[1]);
            lastOver = solo.getName() + " survived " + rr + "!|" + record + "|0";
            for (Player p : online) {
                String headline = p == solo ? "You survived " + rr + "!" : solo.getName() + " survived " + rr + "!";
                Main.server.clientHandler.sendMessage(p.getServerID(), Packet.OVER, headline + "|" + record + "|" + (beat && p == solo ? 1 : 0));
            }
        } else {
            int best = Integer.parseInt(rec[3]);
            boolean beat = rounds > best;
            if (beat) {
                rec[3] = "" + rounds;
                rec[4] = names.toString().replace(" & ", "/").replace(", ", "/");
                rec[5] = "" + (playing - 1);
                rec[6] = date;
                saveRecords(all);
            }
            String headline = names + (diedThisRound.size() > 1 ? " WIN! Survived " : " WINS! Survived ") + rr;
            // "against 2 other players" for one record holder; "in a 3-player game" when it was shared
            int others = Integer.parseInt(rec[5]);
            String field = rec[4].contains("/") ? "in a " + (others + 1) + "-player game" : "against " + others + (others == 1 ? " other player" : " other players");
            String record = (beat ? "New " + world + " record! " : world + " record: ") + rec[3] + (rec[3].equals("1") ? " round" : " rounds") + " by " + rec[4].replace("/", " & ")
                    + ", " + field + " (" + rec[6] + ")";
            lastOver = headline + "|" + record + "|0";
            sendAll(Packet.OVER, lastOver);
        }
        System.out.println("[Lava] Game over in the " + world + " after " + rr + " (" + names + ")");
        sendAll(Packet.RECORDS, recordsLine());
        for (Player p : online)
            p.inGame = false;
        room.hazards.gameEnded();
        setPhase(Phase.OVER, OVER_MS);
        if (!room.solo)
            Rooms.menus();
    }

    /* records, one line per world:
         <world> <solo rounds> <name> <date> <multiplayer rounds> <names> <others> <date>
       (before there were worlds the file was one line without the world number: the meadow's) */
    private String[][] loadRecords() {
        String[][] all = new String[Worlds.COUNT][];
        for (int i = 0; i < all.length; i++)
            all[i] = new String[]{"0", "-", "-", "0", "-", "0", "-"};
        File f = new File(Main.server.dataDirectory, "lava_records.txt");
        if (!f.exists())
            return all;
        for (String line : FileHandler.loadFileAsString(f.getPath()).split("\n")) {
            String[] parts = line.trim().split("\\s+");
            try {
                if (parts.length == 7)
                    all[Worlds.MEADOW] = parts;
                else if (parts.length == 8) {
                    int w = Integer.parseInt(parts[0]) - 1;
                    if (w >= 0 && w < Worlds.COUNT)
                        all[w] = java.util.Arrays.copyOfRange(parts, 1, 8);
                }
            } catch (NumberFormatException e) { /* skip a bad line */ }
        }
        return all;
    }

    /* RECORDS: <world>,<solo rounds>,<holder>,<multiplayer rounds>,<holders>;... */
    private String recordsLine() {
        String[][] all = loadRecords();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < all.length; i++)
            b.append(i == 0 ? "" : ";").append(i + 1).append(',').append(all[i][0]).append(',').append(all[i][1])
             .append(',').append(all[i][3]).append(',').append(all[i][4]);
        return b.toString();
    }

    private void saveRecords(String[][] all) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < all.length; i++)
            b.append(i + 1).append(' ').append(String.join(" ", all[i])).append('\n');
        FileHandler.writeFile(new File(Main.server.dataDirectory, "lava_records.txt").getPath(), b.toString());
    }

    // ------------------------------------------------------------ helpers

    private int aliveCount() {
        int n = 0;
        for (Player p : room.players())
            if (p.alive && p.inGame)
                n++;
        return n;
    }

    private String list(List<int[]> t) {
        StringBuilder b = new StringBuilder();
        for (int[] xy : t)
            b.append(b.length() == 0 ? "" : ";").append(xy[0]).append(',').append(xy[1]);
        return b.toString();
    }

    private void sendAll(String type, String data) {
        for (Player p : room.players())
            Main.server.clientHandler.sendMessage(p.getServerID(), type, data);
    }

    public Phase phase() { return phase; }
}
