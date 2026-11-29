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
    record. With others, the world is picked at random, the last one standing
    wins, and from round 16 you can shove each other (World.java).

    Everything here runs on the server thread (NIOServer calls tick() from its
    loop, and packets arrive on the same thread), so there is nothing to lock.

    Packets:
        client -> server
            PICK  <id> <1-6>                    the solo player picks a world
        server -> client
            PHASE <id> <phase> <round> <ms left> <alive> <playing>
                  phase: IDLE, PICK (waiting for the solo player to pick a world),
                  LOBBY (next game counting down), READY, BUBBLE, CALM, LAVA, OVER
            TILES <id> BUBBLE|LAVA|NONE <x,y;x,y;...>
            ALIVE <id> <player id> 1|0 [cause]  1 = playing, 0 = dead or spectating.
                  cause, when someone dies: LAVA, RIVER, ERUPTION, SNAKE, ALIEN, LASER, LEFT
            OVER  <id> <headline>|<record line>|<1 if you just set the world record>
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

    public enum Phase { IDLE, PICK, LOBBY, READY, BUBBLE, CALM, LAVA, OVER }

    public static final long LOBBY_MS = 6000;      // countdown before a multiplayer game
    public static final long SOLO_LOBBY_MS = 3000; // after the solo player picks a world
    public static final long OVER_MS = 8000;       // results on screen
    public static final long LAVA_MS = 1600;       // how long the lava stays hot
    public static final int FIRST_ROUND = Integer.getInteger("lava.firstRound", 1);       // for testing: start games later
    public static final int PUSHING_ROUND = Integer.getInteger("lava.pushingRound", 16);   // "after round 15" (lower it for testing)

    private static Phase phase = Phase.IDLE;
    private static long phaseEnds;
    private static int round;
    private static int playing;                    // players the game started with
    private static int picked = -1;                // the world the solo player picked
    private static List<int[]> tiles = new ArrayList<>();
    private static boolean[][] hot = new boolean[World.HEIGHT][World.WIDTH];
    private static final List<Player> diedThisRound = new ArrayList<>();
    private static String lastOver;                // the results as a latecomer sees them
    private static final Random random = new Random();

    // ------------------------------------------------------------ the clock

    /* tick(now): called by the server loop several times a second */
    public static void tick(long now) {
        World.tick(now);
        Hazards.tick(now);
        List<Player> online = Main.game.playerHandler.players();
        if (phase == Phase.IDLE) {
            if (!online.isEmpty())
                waitForGame(online);
            return;
        }
        if (phase == Phase.PICK) {
            if (online.isEmpty()) setPhase(Phase.IDLE, 0);
            else if (online.size() > 1) waitForGame(online);   // somebody joined: it's a multiplayer game now
            return;
        }
        if (now < phaseEnds)
            return;
        switch (phase) {
            case LOBBY:
                if (online.isEmpty()) setPhase(Phase.IDLE, 0);
                else if (online.size() == 1 && picked < 0) waitForGame(online);
                else startGame(online);
                break;
            case READY:
                sendAll(Packet.TILES, "BUBBLE " + list(tiles));
                setPhase(Phase.BUBBLE, Math.max(1200, 3000 - 120L * (round - 1)));
                break;
            case BUBBLE:
                sendAll(Packet.TILES, "NONE");
                setPhase(Phase.CALM, Math.max(1000, 2600 - 100L * (round - 1)));
                break;
            case CALM:
                for (int[] t : tiles)
                    hot[t[1]][t[0]] = true;
                sendAll(Packet.TILES, "LAVA " + list(tiles));
                setPhase(Phase.LAVA, LAVA_MS);
                for (Player p : online)
                    if (playingNow(p) && hot[p.getY()][p.getX()])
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
                for (Player p : online)
                    p.alive = true;    // between games nobody is spectating
                phase = Phase.IDLE;     // nobody is a ghost now, so...
                World.unstack();        // ...anyone sharing a tile gets moved apart
                for (Player p : online)
                    sendAll(Packet.ALIVE, p.getGameID() + " 1");
                if (online.isEmpty()) setPhase(Phase.IDLE, 0);
                else waitForGame(online);
                break;
            default:
        }
    }

    /* between games: alone, you pick a world; with others, a countdown */
    private static void waitForGame(List<Player> online) {
        picked = -1;
        if (online.size() == 1) {
            setPhase(Phase.PICK, 0);
            Main.server.clientHandler.messageToPlayers("Pick a world to play in.");
        } else
            setPhase(Phase.LOBBY, LOBBY_MS);
    }

    /* the solo player picked world n (1 to 6) */
    public static void pick(Player P, String n) {
        int w;
        try {
            w = Integer.parseInt(n.trim()) - 1;
        } catch (NumberFormatException e) {
            return;
        }
        boolean solo = Main.game.playerHandler.players().size() == 1;
        if (w < 0 || w >= Worlds.COUNT || !solo || !(phase == Phase.PICK || phase == Phase.LOBBY && picked >= 0))
            return;
        picked = w;
        if (w != World.current())
            World.setWorld(w);
        setPhase(Phase.LOBBY, SOLO_LOBBY_MS);
    }

    private static void startGame(List<Player> online) {
        int w = online.size() == 1 && picked >= 0 ? picked : random.nextInt(Worlds.COUNT);
        picked = -1;
        if (w != World.current())
            World.setWorld(w);
        playing = online.size();
        round = FIRST_ROUND - 1;
        for (Player p : online) {
            p.alive = true;
            p.inGame = true;
            p.roundsSurvived = 0;
            sendAll(Packet.ALIVE, p.getGameID() + " 1");
        }
        World.unstack();
        Hazards.gameStarted(System.currentTimeMillis());
        Main.server.clientHandler.messageToPlayers(playing == 1 ? "The floor is lava! Good luck." : "The floor is lava! " + playing + " players. Last one standing wins.");
        nextRound();
    }

    private static void nextRound() {
        round++;
        diedThisRound.clear();
        tiles = pickTiles();
        if (round == PUSHING_ROUND && playing > 1)
            Main.server.clientHandler.messageToPlayers("Round " + round + ": PUSHING IS ON! Walk into a player to shove them. Walk back into them to hold your ground.");
        setPhase(Phase.READY, round == 1 ? 3000 : 1600);
    }

    private static void setPhase(Phase p, long ms) {
        phase = p;
        phaseEnds = System.currentTimeMillis() + ms;
        sendAll(Packet.PHASE, phaseLine(ms));
    }

    private static String phaseLine(long ms) {
        return phase + " " + round + " " + Math.max(0, ms) + " " + aliveCount() + " " + playing;
    }

    private static void cool() {
        hot = new boolean[World.HEIGHT][World.WIDTH];
    }

    // ------------------------------------------------------------ what the rest of the server asks

    /** a game is being played right now */
    public static boolean running() {
        return phase == Phase.READY || phase == Phase.BUBBLE || phase == Phase.CALM || phase == Phase.LAVA;
    }

    /** this player is in the game being played, and alive */
    public static boolean playingNow(Player P) {
        return running() && P.alive && P.inGame;
    }

    /** dead or spectating: walks through everyone, and nothing can hurt them */
    public static boolean ghost(Player P) {
        return (running() || phase == Phase.OVER) && !(P.alive && P.inGame);
    }

    /** late in a multiplayer game, players can shove each other */
    public static boolean pushing() {
        return running() && round >= PUSHING_ROUND && playing > 1;
    }

    public static int round() { return round; }

    /** lava on this tile right now: the game's, or a volcano's */
    public static boolean hotAt(int x, int y) {
        return (phase == Phase.LAVA && x >= 0 && y >= 0 && x < World.WIDTH && y < World.HEIGHT && hot[y][x]) || Hazards.hotAt(x, y);
    }

    // ------------------------------------------------------------ the lava

    /* more tiles every round, and more of them near the players, so standing still never works for long.
       only ground someone could be standing on: walkable, not already lava, reachable from the spawn */
    private static List<int[]> pickTiles() {
        List<int[]> floor = World.ground(World.spawnX(), World.spawnY());
        int want = Math.min(4 + 4 * round, (int) (floor.size() * 0.7));
        List<Player> alive = new ArrayList<>();
        for (Player p : Main.game.playerHandler.players())
            if (p.alive && p.inGame)
                alive.add(p);
        List<int[]> picked = new ArrayList<>();
        while (picked.size() < want && !floor.isEmpty()) {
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
        return picked;
    }

    static void kill(Player p, String how, String cause) {
        if (!p.alive)
            return;
        p.alive = false;
        p.slideDir = 0;
        p.roundsSurvived = round - 1;
        diedThisRound.add(p);
        sendAll(Packet.ALIVE, p.getGameID() + " 0 " + cause);
        Main.server.clientHandler.messageToPlayers(p.getName() + how);
        if (aliveCount() == 0)
            gameOver();
        else
            sendAll(Packet.PHASE, phaseLine(phaseEnds - System.currentTimeMillis()));
    }

    // ------------------------------------------------------------ hooks from World

    /* a player is logging in: in a game already running they spectate */
    public static void prepare(Player P) {
        P.alive = !(running() || phase == Phase.OVER);
        P.inGame = false;
    }

    /* ...and is now on the map: show them the game as it stands */
    public static void joined(Player P) {
        int me = P.getServerID();
        Main.server.clientHandler.sendMessage(me, Packet.PHASE, phaseLine(phaseEnds - System.currentTimeMillis()));
        if (phase == Phase.BUBBLE)
            Main.server.clientHandler.sendMessage(me, Packet.TILES, "BUBBLE " + list(tiles));
        if (phase == Phase.LAVA)
            Main.server.clientHandler.sendMessage(me, Packet.TILES, "LAVA " + list(tiles));
        for (Player other : Main.game.playerHandler.players())
            if (other != P)
                Main.server.clientHandler.sendMessage(me, Packet.ALIVE, other.getGameID() + " " + (other.alive ? 1 : 0));
        sendAll(Packet.ALIVE, P.getGameID() + " " + (P.alive ? 1 : 0));
        if (phase == Phase.OVER && lastOver != null) {
            Main.server.clientHandler.sendMessage(me, Packet.OVER, lastOver);
            Main.server.clientHandler.sendText(me, "A game just ended. The next one starts soon.");
        } else if (running())
            Main.server.clientHandler.sendText(me, "A game is on. You're spectating until it ends.");
        else
            Main.server.clientHandler.sendText(me, "World " + (World.current() + 1) + ": " + World.name() + ". " + Worlds.BLURB[World.current()]);
    }

    /* a living player stepped, slid or was shoved onto a tile */
    public static void arrived(Player P) {
        if (!playingNow(P))
            return;
        int x = P.getX(), y = P.getY();
        if (phase == Phase.LAVA && hot[y][x])
            kill(P, " walked into the lava!", "LAVA");
        else if (World.deadly(x, y))
            kill(P, " walked into a river of lava!", "RIVER");
        else
            Hazards.arrived(P);
    }

    /* a player logged out or dropped: leaving a game counts as losing it */
    public static void left(Player P) {
        if (playingNow(P))
            kill(P, " left the game.", "LEFT");
        P.alive = false;
    }

    // ------------------------------------------------------------ the end

    private static void gameOver() {
        int rounds = round - 1;
        int w = World.current();
        String world = Worlds.NAMES[w];
        List<Player> online = Main.game.playerHandler.players();
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < diedThisRound.size(); i++)
            names.append(i == 0 ? "" : (i == diedThisRound.size() - 1 ? " & " : ", ")).append(diedThisRound.get(i).getName());
        String rr = rounds + (rounds == 1 ? " round" : " rounds");
        String[][] all = loadRecords();
        String[] rec = all[w];
        String date = new SimpleDateFormat("yyyy-MM-dd").format(new Date());

        if (playing == 1) {
            Player solo = diedThisRound.get(0);
            int best = Integer.parseInt(rec[0]);
            boolean beat = rounds > best;
            if (beat) {
                rec[0] = "" + rounds;
                rec[1] = solo.getName();
                rec[2] = date;
                saveRecords(all);
            }
            String record = world + " world record: " + rec[0] + (rec[0].equals("1") ? " round" : " rounds");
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
        for (Player p : online)
            p.inGame = false;
        Hazards.gameEnded();
        setPhase(Phase.OVER, OVER_MS);
    }

    /* records, one line per world:
         <world> <solo rounds> <name> <date> <multiplayer rounds> <names> <others> <date>
       (before there were worlds the file was one line without the world number: the meadow's) */
    private static String[][] loadRecords() {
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

    private static void saveRecords(String[][] all) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < all.length; i++)
            b.append(i + 1).append(' ').append(String.join(" ", all[i])).append('\n');
        FileHandler.writeFile(new File(Main.server.dataDirectory, "lava_records.txt").getPath(), b.toString());
    }

    // ------------------------------------------------------------ helpers

    private static int aliveCount() {
        int n = 0;
        for (Player p : Main.game.playerHandler.players())
            if (p.alive && p.inGame)
                n++;
        return n;
    }

    private static String list(List<int[]> t) {
        StringBuilder b = new StringBuilder();
        for (int[] xy : t)
            b.append(b.length() == 0 ? "" : ";").append(xy[0]).append(',').append(xy[1]);
        return b.toString();
    }

    private static void sendAll(String type, String data) {
        for (Player p : Main.game.playerHandler.players())
            Main.server.clientHandler.sendMessage(p.getServerID(), type, data);
    }

    public static Phase phase() { return phase; }
}
