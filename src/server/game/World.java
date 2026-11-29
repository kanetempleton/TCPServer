/*
    The world: one small map that every logged-in player shares.
    Written by Kane Templeton, 2026 (the part of the game the 2019 version never got to)

    Everything here runs on the server thread, the one that reads packets,
    so there is nothing to lock.

    New packets (same frame format as the rest):

        client -> server
            MOVE   <id> N|S|E|W           take one step
            CHAT   <id> <text>            say something

        server -> client
            YOU    <id> <player id>       which of the players is you
            MAP    <id> <width> <height> <rows>   the map, one character per tile
            PLAYER <id> <player id> <name> <x> <y>   a player appeared or moved
            LEAVE  <id> <player id>       a player left
            CHAT   <id> <name> <text>     someone said something
 */
package server.game;

import java.io.File;

import server.ClientHandler;
import server.Main;
import server.Packet;
import server.game.entity.player.Player;
import server.util.FileHandler;

public class World {

    /*  # rock, ~ water: blocked.   . grass, = path: walkable.  */
    public static final String[] MAP = {
        "#########################",
        "#.......~~~~....#.......#",
        "#.......~~~~....#..==...#",
        "#...##..~~~.....#..==...#",
        "#...##.....=====....##..#",
        "#..........=..........#.#",
        "#====......=....~~~...#.#",
        "#...=......=....~~~.....#",
        "#...=..##..=..........#.#",
        "#...======.====.....###.#",
        "#.........#...=.........#",
        "#.~~......#...=....##...#",
        "#.~~..........=.........#",
        "#########################",
    };
    public static final int WIDTH = MAP[0].length(), HEIGHT = MAP.length;
    public static final int SPAWN_X = 12, SPAWN_Y = 4;

    public static final int MAX_CHAT = 80;
    public static final long MOVE_GAP_MS = 110;   // fastest a player may step
    public static final long CHAT_GAP_MS = 600;   // fastest a player may talk

    public static boolean walkable(int x, int y) {
        if (x < 0 || y < 0 || x >= WIDTH || y >= HEIGHT)
            return false;
        char t = MAP[y].charAt(x);
        return t == '.' || t == '=';
    }

    /* join(P):
        a player has logged in: put them on the map,
        tell them about everyone, and tell everyone about them
    */
    public static void join(Player P) {
        loadPosition(P);
        ClientHandler ch = Main.server.clientHandler;
        int me = P.getServerID();
        ch.sendMessage(me, Packet.YOU, "" + P.getGameID());
        StringBuilder rows = new StringBuilder();
        for (String r : MAP)
            rows.append(r);
        ch.sendMessage(me, Packet.MAP, WIDTH + " " + HEIGHT + " " + rows);
        for (Player other : Main.game.playerHandler.players())
            if (other != P)
                ch.sendMessage(me, Packet.PLAYER, describe(other));
        broadcast(Packet.PLAYER, describe(P));
        Lava.joined(P);
    }

    /* leave(P):
        a player has logged out or dropped: save where they were, tell everyone
    */
    public static void leave(Player P) {
        Lava.left(P);
        savePosition(P);
        for (Player other : Main.game.playerHandler.players())
            if (other != P)
                Main.server.clientHandler.sendMessage(other.getServerID(), Packet.LEAVE, "" + P.getGameID());
    }

    /* move(P, dir):
        one step north, south, east or west, if the tile there is walkable
    */
    public static void move(Player P, String dir) {
        long now = System.currentTimeMillis();
        if (now - P.lastMove < MOVE_GAP_MS)
            return;
        int x = P.getX(), y = P.getY();
        switch (dir) {
            case "N": y--; break;
            case "S": y++; break;
            case "E": x++; break;
            case "W": x--; break;
            default: return;
        }
        if (!walkable(x, y))
            return;
        P.lastMove = now;
        P.setPosition(x, y);
        broadcast(Packet.PLAYER, describe(P));
        Lava.moved(P);
    }

    /* chat(P, text):
        pass a line of chat to everyone.
        brackets and % are removed so nobody can type a packet boundary into a chat line.
    */
    public static void chat(Player P, String text) {
        long now = System.currentTimeMillis();
        if (now - P.lastChat < CHAT_GAP_MS)
            return;
        String clean = text.replaceAll("[\\[\\]%\\p{Cntrl}]", "").trim();
        if (clean.isEmpty())
            return;
        if (clean.length() > MAX_CHAT)
            clean = clean.substring(0, MAX_CHAT);
        P.lastChat = now;
        System.out.println("[Chat] " + P.getName() + ": " + clean);
        broadcast(Packet.CHAT, P.getName() + " " + clean);
    }

    private static String describe(Player P) {
        return P.getGameID() + " " + P.getName() + " " + P.getX() + " " + P.getY();
    }

    private static void broadcast(String type, String data) {
        for (Player p : Main.game.playerHandler.players())
            Main.server.clientHandler.sendMessage(p.getServerID(), type, data);
    }

    // ----- where a player was: line 2 of their account file, "x y" -----

    private static String accountPath(Player P) {
        return Main.server.dataDirectory + "/users/" + P.getName().toLowerCase() + ".txt";
    }

    private static void loadPosition(Player P) {
        int x = SPAWN_X, y = SPAWN_Y;
        File f = new File(accountPath(P));
        if (f.exists()) {
            String[] lines = FileHandler.loadFileAsString(f.getPath()).split("\n");
            if (lines.length > 1) {
                try {
                    String[] xy = lines[1].trim().split(" ");
                    int lx = Integer.parseInt(xy[0]), ly = Integer.parseInt(xy[1]);
                    if (walkable(lx, ly)) {
                        x = lx;
                        y = ly;
                    }
                } catch (RuntimeException e) { /* a bad line: start at the spawn */ }
            }
        }
        P.setPosition(x, y);
    }

    private static void savePosition(Player P) {
        File f = new File(accountPath(P));
        if (!f.exists())
            return;
        String hash = FileHandler.loadFileAsString(f.getPath()).split("\n")[0].trim();
        FileHandler.writeFile(f.getPath(), hash + "\n" + P.getX() + " " + P.getY() + "\n");
    }
}
