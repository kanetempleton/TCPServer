/*
    The world: the map every logged-in player shares, and how they move on it.
    Written by Kane Templeton, 2026 (the part of the game the 2019 version never got to)

    There are six worlds (Worlds.java). One of them is the current world, and
    everybody online is in it. The game (Lava.java) changes the world between
    games: the solo player picks one, a multiplayer game gets a random one.

    Moving:
        - players are solid: you can't walk onto a tile another player is on.
          The dead and the spectators are ghosts and walk through everyone.
        - in a game, walking into another player shoves them a tile, and you
          step into their place. If they are walking into you at the same
          time, the two pushes cancel out.
        - on ice you slide: you keep going the way you were going until you
          reach a tile that isn't ice, or something stops you.
        - a moon crater is like a lava river: off limits outside a game, and in
          one, step (or get shoved) into it and you fall in.
        - a player a UFO is beaming up can't walk, and can't be shoved.
        - in the desert you can wade into the water (and drink: Hazards.java).
          The game's lava never falls on water.
        - Pac-Man: you start in the ghost house, and once you've stepped out of
          it (and its door) you can't go back in. The tunnel on the middle row
          wraps round to the other side of the map.
        - Chaos: the walls are dealt again every round (Hazards.java decides
          where, this class keeps them and sends the new map), and sometimes
          your controls are reversed.

    Everything here runs on the server thread, the one that reads packets,
    so there is nothing to lock.

    Packets (same frame format as the rest):

        client -> server
            MOVE   <id> N|S|E|W           take one step
            CHAT   <id> <text>            say something

        server -> client
            YOU    <id> <player id>       which of the players is you
            WORLD  <id> <number> <name> <step ms>   the world: 1 to 8, and how fast you can walk in it
            MAP    <id> <width> <height> <rows>     its map, one character per tile (see Worlds.java)
            PLAYER <id> <player id> <name> <x> <y>  a player appeared or moved
            LEAVE  <id> <player id>       a player left
            CHAT   <id> <name> <text>     someone said something
 */
package server.game;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import server.ClientHandler;
import server.Main;
import server.Packet;
import server.game.entity.player.Player;
import server.util.FileHandler;

public class World {
    final Room room;

    World(Room room) {
        this.room = room;
    }


    public static final int WIDTH = 25, HEIGHT = 14;
    public static final int MAX_CHAT = 80;
    public static final long CHAT_GAP_MS = 600;   // fastest a player may talk
    public static final long SLIDE_MS = 85;       // one tile of sliding on ice
    public static final long PUSH_BACK_MS = 350;  // walking into someone this recently counts as pushing back

    private int world = Worlds.MEADOW;

    // ------------------------------------------------------------ the current world

    public int current() { return world; }
    public String name() { return Worlds.NAMES[world]; }
    public long stepMs() { return Worlds.STEP_MS[world]; }
    public int spawnX() { return Worlds.SPAWN[world][0]; }
    public int spawnY() { return Worlds.SPAWN[world][1]; }

    private char[][] live;   // Chaos: this round's map

    public char tile(int x, int y) {
        if (x < 0 || y < 0 || x >= WIDTH || y >= HEIGHT)
            return '#';
        if (world == Worlds.CHAOS && live != null)
            return live[y][x];
        return Worlds.MAPS[world][y].charAt(x);
    }

    /** Chaos: a new map for everyone (its edge stays) */
    public void reshape(char[][] map) {
        live = map;
        for (Player p : room.players())
            sendMap(p);
    }

    /** Pac-Man: the ghost house or its door */
    public boolean house(int x, int y) {
        char t = tile(x, y);
        return world == Worlds.PACMAN && (t == 'H' || t == '-');
    }

    /** Pac-Man's floor: anywhere but a wall (the house too) */
    private static boolean pacFloor(char t) {
        return t == '*' || t == ',' || t == 'H' || t == '-';
    }

    /** a lane of a city road (< > ^ v, the way it goes) or a crossing (+) */
    public static boolean road(char t) {
        return t == '<' || t == '>' || t == '^' || t == 'v' || t == '+';
    }

    /** a tile you can set foot on (lava and craters included: you just won't survive them). A volcano's stone can't be walked on. */
    public boolean walkable(int x, int y) {
        char t = tile(x, y);
        return (t == '.' || t == '=' || t == '_' || t == 'L' || t == 'O' || road(t) || water(x, y) || pacFloor(t)) && !room.hazards.stoneAt(x, y);
    }

    /** desert water: you can wade in and drink, and the lava never falls on it */
    public boolean water(int x, int y) {
        return world == Worlds.DESERT && tile(x, y) == '~';
    }

    /** a moon crater: fall in and you die */
    public boolean crater(int x, int y) { return tile(x, y) == 'O'; }

    /** ground: where players are put, and where the game's lava can fall */
    public boolean safe(int x, int y) {
        char t = tile(x, y);
        return (t == '.' || t == '=' || t == '_' || road(t) || pacFloor(t)) && !room.hazards.stoneAt(x, y) && !room.hazards.hotAt(x, y);
    }

    public boolean ice(int x, int y) { return tile(x, y) == '_'; }

    /** a lava river, or lava from an eruption */
    public boolean deadly(int x, int y) { return tile(x, y) == 'L' || tile(x, y) == 'O' || room.hazards.hotAt(x, y); }

    /* outside a game nobody may walk into a lava river; in one, the living may (once) */
    private boolean canEnter(Player P, int x, int y) {
        if (!walkable(x, y))
            return false;
        if (P.leftHouse && house(x, y) && !room.lava.ghost(P))
            return false;                     // Pac-Man: no going back into the ghost house
        return !deadly(x, y) || room.lava.playingNow(P);
    }

    /** the solid player on this tile, other than "except", or null */
    public Player solidAt(int x, int y, Player except) {
        for (Player p : room.players())
            if (p != except && p.getX() == x && p.getY() == y && !room.lava.ghost(p))
                return p;
        return null;
    }

    /* switch to another world: everybody online moves there */
    public void setWorld(int w) {
        world = w;
        live = null;
        room.hazards.reset();
        List<Player> online = room.players();
        for (Player p : online) {
            p.slideDir = 0;
            sendWorld(p);
        }
        List<int[]> spots = world == Worlds.PACMAN ? houseTiles() : ground(spawnX(), spawnY());
        int take = world == Worlds.PACMAN ? spots.size() : Math.min(spots.size(), Math.max(12, online.size() * 4));
        List<int[]> near = new ArrayList<>(spots.subList(0, take));
        Collections.shuffle(near);
        int i = 0;
        for (Player p : online) {
            int[] s = i < near.size() ? near.get(i++) : spots.get(0);
            p.setPosition(s[0], s[1]);
        }
        for (Player p : online)
            broadcast(Packet.PLAYER, describe(p));
        room.message("World " + (w + 1) + ": " + name() + ". " + Worlds.BLURB[w]);
    }

    private void sendWorld(Player p) {
        Main.server.clientHandler.sendMessage(p.getServerID(), Packet.WORLD, (world + 1) + " " + name() + " " + stepMs());
        sendMap(p);
    }

    private void sendMap(Player p) {
        StringBuilder rows = new StringBuilder();
        for (int y = 0; y < HEIGHT; y++)
            for (int x = 0; x < WIDTH; x++)
                rows.append(tile(x, y));
        Main.server.clientHandler.sendMessage(p.getServerID(), Packet.MAP, WIDTH + " " + HEIGHT + " " + rows);
    }

    /** Pac-Man: the inside of the ghost house, middle first */
    public List<int[]> houseTiles() {
        List<int[]> out = new ArrayList<>();
        for (int y = 0; y < HEIGHT; y++)
            for (int x = 0; x < WIDTH; x++)
                if (tile(x, y) == 'H')
                    out.add(new int[]{x, y});
        out.sort((a, b) -> Math.abs(a[0] - spawnX()) + Math.abs(a[1] - spawnY()) - Math.abs(b[0] - spawnX()) - Math.abs(b[1] - spawnY()));
        return out;
    }

    /** ground on the map itself, whatever lava or stone is on it right now */
    public boolean terrain(int x, int y) {
        char t = tile(x, y);
        return t == '.' || t == '=' || t == '_' || road(t) || pacFloor(t);
    }

    /* the ground that's safe right now, among the map's ground reachable from (x, y), nearest first.
       The search goes by the map itself: a volcano's lava or stone on (x, y) or in the way doesn't
       hide the rest of the map. (It used to, and when an eruption landed on the spawn, the game
       found no ground for its lava and whole rounds went by with none.) */
    public List<int[]> ground(int x, int y) {
        List<int[]> out = new ArrayList<>();
        if (!terrain(x, y))
            return out;
        boolean[][] seen = new boolean[HEIGHT][WIDTH];
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        seen[y][x] = true;
        queue.add(new int[]{x, y});
        while (!queue.isEmpty()) {
            int[] t = queue.poll();
            if (safe(t[0], t[1]))
                out.add(t);
            int[][] next = {{t[0] + 1, t[1]}, {t[0] - 1, t[1]}, {t[0], t[1] + 1}, {t[0], t[1] - 1}};
            for (int[] n : next)
                if (terrain(n[0], n[1]) && !seen[n[1]][n[0]]) {
                    seen[n[1]][n[0]] = true;
                    queue.add(n);
                }
        }
        return out;
    }

    /* the nearest piece of ground to (x, y) with nobody on it */
    private int[] freeSpot(int x, int y, Player P) {
        List<int[]> spots = terrain(x, y) ? ground(x, y) : ground(spawnX(), spawnY());
        for (int[] s : spots)
            if ((room.lava.ghost(P) || solidAt(s[0], s[1], P) == null) && !room.hazards.blocks(s[0], s[1]) && !room.lava.hotAt(s[0], s[1]))
                return s;
        return new int[]{spawnX(), spawnY()};
    }

    /* players who ended up on the same tile (ghosts coming back to life) get moved apart */
    public void unstack() {
        for (Player p : room.players()) {
            if (room.lava.ghost(p) || solidAt(p.getX(), p.getY(), p) == null && !room.hazards.blocks(p.getX(), p.getY()))
                continue;
            int[] s = freeSpot(p.getX(), p.getY(), p);
            p.setPosition(s[0], s[1]);
            broadcast(Packet.PLAYER, describe(p));
        }
    }

    // ------------------------------------------------------------ players arriving and leaving

    /* join(P):
        a player has logged in: put them on the map,
        tell them about everyone, and tell everyone about them
    */
    public void join(Player P) {
        ClientHandler ch = Main.server.clientHandler;
        int me = P.getServerID();
        ch.sendMessage(me, Packet.YOU, "" + P.getGameID());
        sendWorld(P);
        room.lava.prepare(P);   // a spectator or not, before they are placed among the others
        int[] at = loadPosition(P);
        int[] s = freeSpot(at[0], at[1], P);
        P.setPosition(s[0], s[1]);
        for (Player other : room.players())
            if (other != P)
                ch.sendMessage(me, Packet.PLAYER, describe(other));
        broadcast(Packet.PLAYER, describe(P));
        room.lava.joined(P);
        room.hazards.joined(P);
    }

    /* leave(P):
        a player has logged out or dropped: save where they were, tell everyone
    */
    public void leave(Player P) {
        room.lava.left(P);
        savePosition(P);
        for (Player other : room.players())
            if (other != P)
                Main.server.clientHandler.sendMessage(other.getServerID(), Packet.LEAVE, "" + P.getGameID());
    }

    // ------------------------------------------------------------ moving

    public static int[] delta(char dir) {
        switch (dir) {
            case 'N': return new int[]{0, -1};
            case 'S': return new int[]{0, 1};
            case 'E': return new int[]{1, 0};
            case 'W': return new int[]{-1, 0};
            default: return null;
        }
    }

    public static char opposite(char dir) {
        switch (dir) {
            case 'N': return 'S';
            case 'S': return 'N';
            case 'E': return 'W';
            case 'W': return 'E';
            default: return 0;
        }
    }

    /* move(P, dir):
        one step north, south, east or west: blocked by walls and by other
        players, or, in a game, a shove
    */
    public void move(Player P, String d) {
        if (d.length() != 1 || delta(d.charAt(0)) == null)
            return;
        char dir = d.charAt(0);
        long now = System.currentTimeMillis();
        if (now < P.reverseUntil)
            dir = opposite(dir);  // Chaos: reversed controls
        P.lastDir = dir;          // remembered even when the step itself is too soon: it's how pushing back works
        P.lastDirAt = now;
        if (P.slideDir != 0)
            return;               // no steering on ice
        if (P.abductedBy != 0)
            return;               // caught in a UFO's beam
        if (now - P.lastMove < (now < P.slowUntil ? stepMs() * 2 : stepMs()) - 20)
            return;               // (in Chaos, slowed down: every step takes twice as long)
        int[] v = delta(dir);
        int tx = wrapX(P.getX() + v[0], ty(P, v)), ty = P.getY() + v[1];
        if (!canEnter(P, tx, ty) || room.hazards.blocks(tx, ty))
            return;
        P.portalLock = false;     // a real step: the next portal works again
        if (!room.lava.ghost(P)) {
            Player other = solidAt(tx, ty, P);
            if (other != null) {
                P.lastMove = now;
                if (!room.lava.pushing() || !room.lava.playingNow(P) || !room.lava.playingNow(other))
                    return;                                       // blocked
                if (other.lastDir == opposite(dir) && now - other.lastDirAt < PUSH_BACK_MS)
                    return;                                       // they're pushing back: nobody moves
                if (other.abductedBy != 0)
                    return;                                       // the UFO's beam holds them
                int bx = tx + v[0], by = ty + v[1];
                if (!canEnter(other, bx, by) || room.hazards.blocks(bx, by) || solidAt(bx, by, other) != null)
                    return;                                       // nowhere to shove them
                other.slideDir = 0;
                place(other, bx, by, dir);
                if (solidAt(tx, ty, P) != null)
                    return;
            }
        }
        P.lastMove = now;
        place(P, tx, ty, dir);
    }

    private static int ty(Player P, int[] v) { return P.getY() + v[1]; }

    /** Pac-Man's tunnel: off one side of the map and on at the other, where the edge is open */
    public int wrapX(int x, int y) {
        if (world != Worlds.PACMAN)
            return x;
        if (x < 0 && tile(0, y) == ',')
            return WIDTH - 1;
        if (x >= WIDTH && tile(WIDTH - 1, y) == ',')
            return 0;
        return x;
    }

    /** Chaos: a portal puts a player down somewhere else */
    public void teleport(Player P, int x, int y) {
        P.slideDir = 0;
        P.portalLock = true;
        P.setPosition(x, y);
        broadcast(Packet.PLAYER, describe(P));
        room.lava.arrived(P);
    }

    /** shove a player one tile (a car does this); false if they can't go there */
    public boolean shove(Player P, char dir) {
        int[] v = delta(dir);
        int bx = P.getX() + v[0], by = P.getY() + v[1];
        if (!canEnter(P, bx, by) || room.hazards.blocks(bx, by) || solidAt(bx, by, P) != null)
            return false;
        P.slideDir = 0;
        place(P, bx, by, dir);
        return true;
    }

    /* put a player on a tile they walked, slid or were shoved onto */
    private void place(Player P, int x, int y, char dir) {
        P.setPosition(x, y);
        if (world == Worlds.PACMAN && !house(x, y))
            P.leftHouse = true;
        broadcast(Packet.PLAYER, describe(P));
        if (ice(x, y)) {
            P.slideDir = dir;
            P.slideNext = System.currentTimeMillis() + SLIDE_MS;
        } else
            P.slideDir = 0;
        room.lava.arrived(P);
    }

    /* tick(now): slide whoever is sliding */
    public void tick(long now) {
        for (Player P : room.players()) {
            if (P.slideDir == 0 || now < P.slideNext)
                continue;
            int[] v = delta(P.slideDir);
            int tx = P.getX() + v[0], ty = P.getY() + v[1];
            if (canEnter(P, tx, ty) && !room.hazards.blocks(tx, ty) && (room.lava.ghost(P) || solidAt(tx, ty, P) == null))
                place(P, tx, ty, P.slideDir);
            else
                P.slideDir = 0;   // stopped by something: you can walk again
        }
    }

    /* chat(P, text):
        pass a line of chat to everyone.
        brackets and % are removed so nobody can type a packet boundary into a chat line.
    */
    public void chat(Player P, String text) {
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

    public String describe(Player P) {
        return P.getGameID() + " " + P.getName() + " " + P.getX() + " " + P.getY();
    }

    public void broadcast(String type, String data) {
        for (Player p : room.players())
            Main.server.clientHandler.sendMessage(p.getServerID(), type, data);
    }

    // ----- where a player was: line 2 of their account file, "world x y" (just "x y" before there were worlds) -----

    private String accountPath(Player P) {
        return Main.server.dataDirectory + "/users/" + P.getName().toLowerCase() + ".txt";
    }

    /* where they were last time, if it was in this world; otherwise the spawn */
    private int[] loadPosition(Player P) {
        int[] at = {spawnX(), spawnY()};
        if (P.guest)
            return at;
        File f = new File(accountPath(P));
        if (f.exists()) {
            String[] lines = FileHandler.loadFileAsString(f.getPath()).split("\n");
            if (lines.length > 1) {
                try {
                    String[] w = lines[1].trim().split(" ");
                    int savedWorld = w.length == 3 ? Integer.parseInt(w[0]) - 1 : Worlds.MEADOW;
                    int lx = Integer.parseInt(w[w.length - 2]), ly = Integer.parseInt(w[w.length - 1]);
                    if (savedWorld == world && safe(lx, ly))
                        at = new int[]{lx, ly};
                } catch (RuntimeException e) { /* a bad line: start at the spawn */ }
            }
        }
        return at;
    }

    private void savePosition(Player P) {
        if (P.guest)
            return;
        File f = new File(accountPath(P));
        if (!f.exists())
            return;
        String hash = FileHandler.loadFileAsString(f.getPath()).split("\n")[0].trim();
        FileHandler.writeFile(f.getPath(), hash + "\n" + (world + 1) + " " + P.getX() + " " + P.getY() + "\n");
    }
}
