/*
    THE FLOOR IS LAVA
    The game, finally. Written by Kane Templeton, 2026.

    A game runs in rounds. Each round some tiles bubble for a moment, go quiet
    and look like any other tile, and then turn to lava, killing anyone standing
    on them. Survive the round and the next one has more lava. The game ends
    when everyone is dead. Players who log in during a game spectate until it
    ends; then everyone online plays the next one.

    One player alone is a solo game, with its own world record. With more, the
    last one standing wins, and the multiplayer record keeps who survived the
    most rounds and how many others were playing.

    Everything here runs on the server thread (NIOServer calls tick() from its
    loop, and packets arrive on the same thread), so there is nothing to lock.

    Packets it sends (same frame format as everything else):
        PHASE <id> <phase> <round> <ms left> <alive> <playing>
              phase: IDLE, LOBBY (next game counting down), READY, BUBBLE, CALM, LAVA, OVER
        TILES <id> BUBBLE|LAVA|NONE <x,y;x,y;...>
        ALIVE <id> <player id> 1|0          1 = playing, 0 = dead or spectating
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

    public enum Phase { IDLE, LOBBY, READY, BUBBLE, CALM, LAVA, OVER }

    public static final long LOBBY_MS = 6000;     // countdown before a game
    public static final long OVER_MS = 8000;      // results on screen
    public static final long LAVA_MS = 1600;      // how long the lava stays hot

    private static Phase phase = Phase.IDLE;
    private static long phaseEnds;
    private static int round;
    private static int playing;                    // players the game started with
    private static List<int[]> tiles = new ArrayList<>();
    private static boolean[][] hot = new boolean[World.HEIGHT][World.WIDTH];
    private static final List<Player> diedThisRound = new ArrayList<>();
    private static final Random random = new Random();

    // ------------------------------------------------------------ the clock

    /* tick(now): called by the server loop several times a second */
    public static void tick(long now) {
        List<Player> online = Main.game.playerHandler.players();
        if (phase == Phase.IDLE) {
            if (!online.isEmpty())
                setPhase(Phase.LOBBY, LOBBY_MS);
            return;
        }
        if (now < phaseEnds)
            return;
        switch (phase) {
            case LOBBY:
                if (online.isEmpty()) setPhase(Phase.IDLE, 0);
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
                    if (p.alive && hot[p.getY()][p.getX()])
                        kill(p, " fell into the lava!");
                break;
            case LAVA:
                cool();
                sendAll(Packet.TILES, "NONE");
                for (Player p : online)
                    if (p.alive)
                        p.roundsSurvived = round;
                nextRound();
                break;
            case OVER:
                cool();
                sendAll(Packet.TILES, "NONE");
                for (Player p : online) {
                    p.alive = true;    // between games nobody is spectating
                    sendAll(Packet.ALIVE, p.getGameID() + " 1");
                }
                setPhase(online.isEmpty() ? Phase.IDLE : Phase.LOBBY, LOBBY_MS);
                break;
            default:
        }
    }

    private static void startGame(List<Player> online) {
        playing = online.size();
        round = 0;
        for (Player p : online) {
            p.alive = true;
            p.inGame = true;
            p.roundsSurvived = 0;
            sendAll(Packet.ALIVE, p.getGameID() + " 1");
        }
        Main.server.clientHandler.messageToPlayers(playing == 1 ? "The floor is lava! Good luck." : "The floor is lava! " + playing + " players. Last one standing wins.");
        nextRound();
    }

    private static void nextRound() {
        round++;
        diedThisRound.clear();
        tiles = pickTiles();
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

    // ------------------------------------------------------------ the lava

    /* more tiles every round, and more of them near the players, so standing still never works for long */
    private static List<int[]> pickTiles() {
        // only floor someone could be standing on: walkable, and reachable from the spawn
        boolean[][] reach = new boolean[World.HEIGHT][World.WIDTH];
        List<int[]> floor = new ArrayList<>();
        java.util.ArrayDeque<int[]> queue = new java.util.ArrayDeque<>();
        if (World.walkable(World.SPAWN_X, World.SPAWN_Y)) {
            reach[World.SPAWN_Y][World.SPAWN_X] = true;
            queue.add(new int[]{World.SPAWN_X, World.SPAWN_Y});
        }
        while (!queue.isEmpty()) {
            int[] t = queue.poll();
            floor.add(t);
            int[][] next = {{t[0] + 1, t[1]}, {t[0] - 1, t[1]}, {t[0], t[1] + 1}, {t[0], t[1] - 1}};
            for (int[] n : next)
                if (World.walkable(n[0], n[1]) && !reach[n[1]][n[0]]) {
                    reach[n[1]][n[0]] = true;
                    queue.add(n);
                }
        }
        int want = Math.min(4 + 4 * round, (int) (floor.size() * 0.7));
        List<Player> alive = new ArrayList<>();
        for (Player p : Main.game.playerHandler.players())
            if (p.alive)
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

    private static void kill(Player p, String how) {
        if (!p.alive)
            return;
        p.alive = false;
        p.roundsSurvived = round - 1;
        diedThisRound.add(p);
        sendAll(Packet.ALIVE, p.getGameID() + " 0");
        Main.server.clientHandler.messageToPlayers(p.getName() + how);
        if (aliveCount() == 0)
            gameOver();
        else
            sendAll(Packet.PHASE, phaseLine(phaseEnds - System.currentTimeMillis()));
    }

    // ------------------------------------------------------------ hooks from World

    /* a player logged in: show them the game as it stands */
    public static void joined(Player P) {
        int me = P.getServerID();
        boolean running = phase == Phase.READY || phase == Phase.BUBBLE || phase == Phase.CALM || phase == Phase.LAVA || phase == Phase.OVER;
        P.alive = !running;
        P.inGame = false;
        Main.server.clientHandler.sendMessage(me, Packet.PHASE, phaseLine(phaseEnds - System.currentTimeMillis()));
        if (phase == Phase.BUBBLE)
            Main.server.clientHandler.sendMessage(me, Packet.TILES, "BUBBLE " + list(tiles));
        if (phase == Phase.LAVA || phase == Phase.OVER && !tiles.isEmpty() && hot[tiles.get(0)[1]][tiles.get(0)[0]])
            Main.server.clientHandler.sendMessage(me, Packet.TILES, "LAVA " + list(tiles));
        for (Player other : Main.game.playerHandler.players())
            if (other != P)
                Main.server.clientHandler.sendMessage(me, Packet.ALIVE, other.getGameID() + " " + (other.alive ? 1 : 0));
        sendAll(Packet.ALIVE, P.getGameID() + " " + (P.alive ? 1 : 0));
        if (phase == Phase.OVER && lastOver != null) {
            Main.server.clientHandler.sendMessage(me, Packet.OVER, lastOver);
            Main.server.clientHandler.sendText(me, "A game just ended. The next one starts soon.");
        } else if (running)
            Main.server.clientHandler.sendText(me, "A game is on. You're spectating until it ends.");
    }

    /* a player stepped somewhere */
    public static void moved(Player P) {
        if (phase == Phase.LAVA && P.alive && hot[P.getY()][P.getX()])
            kill(P, " walked into the lava!");
    }

    /* a player logged out or dropped: leaving a game counts as losing it */
    public static void left(Player P) {
        if (P.alive && P.inGame && phase != Phase.LOBBY && phase != Phase.IDLE && phase != Phase.OVER)
            kill(P, " left the game.");
        P.alive = false;
    }

    // ------------------------------------------------------------ the end

    private static String lastOver;   // the results as a latecomer sees them

    private static void gameOver() {
        int rounds = round - 1;
        List<Player> online = Main.game.playerHandler.players();
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < diedThisRound.size(); i++)
            names.append(i == 0 ? "" : (i == diedThisRound.size() - 1 ? " & " : ", ")).append(diedThisRound.get(i).getName());
        String rr = rounds + (rounds == 1 ? " round" : " rounds");
        String[] rec = loadRecords();
        String date = new SimpleDateFormat("yyyy-MM-dd").format(new Date());

        if (playing == 1) {
            Player solo = diedThisRound.get(0);
            int best = Integer.parseInt(rec[0]);
            boolean beat = rounds > best;
            if (beat) {
                rec[0] = "" + rounds;
                rec[1] = solo.getName();
                rec[2] = date;
                saveRecords(rec);
            }
            String record = "World record: " + rec[0] + (rec[0].equals("1") ? " round" : " rounds");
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
                saveRecords(rec);
            }
            String headline = names + (diedThisRound.size() > 1 ? " WIN! Survived " : " WINS! Survived ") + rr;
            // "against 2 other players" for one record holder; "in a 3-player game" when it was shared
            int others = Integer.parseInt(rec[5]);
            String field = rec[4].contains("/") ? "in a " + (others + 1) + "-player game" : "against " + others + (others == 1 ? " other player" : " other players");
            String record = (beat ? "New record! " : "Record: ") + rec[3] + (rec[3].equals("1") ? " round" : " rounds") + " by " + rec[4].replace("/", " & ")
                    + ", " + field + " (" + rec[6] + ")";
            lastOver = headline + "|" + record + "|0";
            sendAll(Packet.OVER, lastOver);
        }
        System.out.println("[Lava] Game over after " + rr + " (" + names + ")");
        for (Player p : online)
            p.inGame = false;
        setPhase(Phase.OVER, OVER_MS);
    }

    // records: solo rounds, name, date, then multiplayer rounds, names, others, date
    private static String[] loadRecords() {
        String[] r = {"0", "-", "-", "0", "-", "0", "-"};
        File f = new File(Main.server.dataDirectory, "lava_records.txt");
        if (f.exists()) {
            String[] parts = FileHandler.loadFileAsString(f.getPath()).trim().split("\\s+");
            if (parts.length == 7)
                r = parts;
        }
        return r;
    }

    private static void saveRecords(String[] r) {
        FileHandler.writeFile(new File(Main.server.dataDirectory, "lava_records.txt").getPath(), String.join(" ", r) + "\n");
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
