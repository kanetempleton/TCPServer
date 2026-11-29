/*
    THE FLOOR IS LAVA: what else is out to get you, world by world.
    Written by Kane Templeton, 2026.

        City     cars drive the roads all the time and shove anyone in the way
        Desert   in a game, a burrow rattles, then a snake comes out and hunts;
                 touch one, or let it touch you, and it bites
        Volcano  in a game, a volcano rumbles, then erupts, dropping lava on a few
                 tiles around it for a moment
        Moon     from round 6, an alien lands, and another every five rounds.
                 They walk toward you and slice you if you get next to them.
                 When you're in a straight line with one, it aims and then
                 fires a laser down that line.

    (Ice and the lava rivers are part of the map: see World.java.)

    Runs on the server thread with everything else.

    Packets it sends:
        NPC <id> <npc id> CAR|SNAKE|ALIEN <x> <y> <N|S|E|W>    appeared or moved
        NPC <id> <npc id> GONE
        FX  <id> RUMBLE <x> <y> <ms>                 this volcano erupts in ms
        FX  <id> RATTLE <x> <y> <ms>                 a snake comes out of this burrow in ms
        FX  <id> AIM <x> <y> <dir> <length> <ms>     an alien at x,y fires this way in ms
        FX  <id> ZAP <x> <y> <dir> <length>          ...and fires
        HOT <id> <x,y;x,y;...> | NONE                where an eruption's lava is
 */
package server.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;

import server.Main;
import server.Packet;
import server.game.entity.player.Player;

public class Hazards {

    static class Npc {
        final int id;
        final String kind;
        int x, y, waits;
        char dir = 'S', aim;
        long nextMove, expires, cooldown, fireAt;
        boolean aiming;

        Npc(int id, String kind, int x, int y) {
            this.id = id;
            this.kind = kind;
            this.x = x;
            this.y = y;
        }
    }

    public static final long CAR_MS = 260, ALIEN_MS = 650, AIM_MS = 1000;
    public static final long RUMBLE_MS = 1700, ERUPTION_MS = 2600, RATTLE_MS = 1300;

    private static final List<Npc> npcs = new ArrayList<>();
    private static int nextId = 1;
    private static final Random random = new Random();

    private static final List<long[]> rumbles = new ArrayList<>();   // {x, y, erupts at}
    private static final List<long[]> rattles = new ArrayList<>();   // {x, y, snake out at}
    private static final Map<Integer, Long> hot = new HashMap<>();   // y * WIDTH + x -> hot until
    private static long nextEruption, nextSnake, nextCar;

    // ------------------------------------------------------------ the game's hooks

    /** a new world: nothing carries over */
    public static void reset() {
        for (Npc n : npcs)
            sendAll(Packet.NPC, n.id + " GONE");
        npcs.clear();
        rumbles.clear();
        rattles.clear();
        if (!hot.isEmpty()) {
            hot.clear();
            sendHot();
        }
    }

    public static void gameStarted(long now) {
        nextEruption = now + 3000;
        nextSnake = now + 2500;
    }

    /** the game is over: the snakes go home, the aliens leave, the volcanoes settle. The cars keep driving. */
    public static void gameEnded() {
        for (Iterator<Npc> it = npcs.iterator(); it.hasNext(); ) {
            Npc n = it.next();
            if (!n.kind.equals("CAR")) {
                sendAll(Packet.NPC, n.id + " GONE");
                it.remove();
            }
        }
        rumbles.clear();
        rattles.clear();
        if (!hot.isEmpty()) {
            hot.clear();
            sendHot();
        }
    }

    /** a car is in the way: nobody walks into one */
    public static boolean blocks(int x, int y) {
        for (Npc n : npcs)
            if (n.kind.equals("CAR") && n.x == x && n.y == y)
                return true;
        return false;
    }

    public static boolean hotAt(int x, int y) {
        return hot.containsKey(y * World.WIDTH + x);
    }

    /** someone logged in: show them what's out there */
    public static void joined(Player P) {
        long now = System.currentTimeMillis();
        int me = P.getServerID();
        for (Npc n : npcs)
            Main.server.clientHandler.sendMessage(me, Packet.NPC, describe(n));
        for (long[] r : rumbles)
            Main.server.clientHandler.sendMessage(me, Packet.FX, "RUMBLE " + r[0] + " " + r[1] + " " + Math.max(0, r[2] - now));
        if (!hot.isEmpty())
            Main.server.clientHandler.sendMessage(me, Packet.HOT, hotList());
    }

    /** a living player stepped (or slid, or was shoved) onto a tile */
    public static void arrived(Player P) {
        int x = P.getX(), y = P.getY();
        if (hotAt(x, y)) {
            Lava.kill(P, " was caught in the eruption!", "ERUPTION");
            return;
        }
        for (Npc n : npcs) {
            if (n.kind.equals("SNAKE") && n.x == x && n.y == y) {
                Lava.kill(P, " stepped on a snake!", "SNAKE");
                return;
            }
            if (n.kind.equals("ALIEN") && Math.abs(n.x - x) <= 1 && Math.abs(n.y - y) <= 1) {
                Lava.kill(P, " got too close to an alien!", "ALIEN");
                return;
            }
        }
    }

    // ------------------------------------------------------------ the clock

    public static void tick(long now) {
        switch (World.current()) {
            case Worlds.CITY: cars(now); break;
            case Worlds.DESERT: if (Lava.running()) snakes(now); break;
            case Worlds.VOLCANO: if (Lava.running()) volcanoes(now); break;
            case Worlds.MOON: if (Lava.running()) aliens(now); break;
            default:
        }
        // eruption lava cools
        boolean changed = false;
        for (Iterator<Map.Entry<Integer, Long>> it = hot.entrySet().iterator(); it.hasNext(); )
            if (it.next().getValue() <= now) {
                it.remove();
                changed = true;
            }
        if (changed)
            sendHot();
    }

    // ------------------------------------------------------------ the city: cars

    private static void cars(long now) {
        int want = Lava.running() ? Math.min(8, 3 + Lava.round() / 3) : 3;
        if (count("CAR") < want && now >= nextCar) {
            nextCar = now + 1500;
            List<int[]> road = new ArrayList<>();
            for (int y = 0; y < World.HEIGHT; y++)
                for (int x = 0; x < World.WIDTH; x++)
                    if (World.tile(x, y) == '=' && npcAt(x, y) == null && World.solidAt(x, y, null) == null)
                        road.add(new int[]{x, y});
            if (!road.isEmpty()) {
                int[] t = road.get(random.nextInt(road.size()));
                Npc car = new Npc(nextId++, "CAR", t[0], t[1]);
                car.dir = "NSEW".charAt(random.nextInt(4));
                car.nextMove = now + CAR_MS;
                npcs.add(car);
                sendAll(Packet.NPC, describe(car));
            }
        }
        for (Npc car : new ArrayList<>(npcs)) {
            if (!car.kind.equals("CAR") || now < car.nextMove)
                continue;
            car.nextMove = now + CAR_MS;
            drive(car);
        }
    }

    /* straight on along the road, turning at junctions now and then, back at a dead end */
    private static void drive(Npc car) {
        List<Character> ways = new ArrayList<>();
        for (char d : "NSEW".toCharArray()) {
            int[] v = World.delta(d);
            if (d != World.opposite(car.dir) && World.tile(car.x + v[0], car.y + v[1]) == '=')
                ways.add(d);
        }
        if (ways.isEmpty())
            ways.add(World.opposite(car.dir));
        char dir = ways.contains(car.dir) && (random.nextInt(10) < 7 || ways.size() == 1) ? car.dir : ways.get(random.nextInt(ways.size()));
        if (car.waits > 3) {   // stuck a while: try any other way
            dir = ways.get(random.nextInt(ways.size()));
            car.waits = 0;
        }
        int[] v = World.delta(dir);
        int nx = car.x + v[0], ny = car.y + v[1];
        if (npcAt(nx, ny) != null) {
            car.waits++;
            return;
        }
        Player p = World.solidAt(nx, ny, null);
        if (p != null && !World.shove(p, dir)) {   // can't shove them anywhere: wait
            car.waits++;
            return;
        }
        car.waits = 0;
        car.dir = dir;
        car.x = nx;
        car.y = ny;
        sendAll(Packet.NPC, describe(car));
    }

    // ------------------------------------------------------------ the desert: snakes

    private static void snakes(long now) {
        int want = Math.min(6, 1 + Lava.round() / 3);
        if (count("SNAKE") + rattles.size() < want && now >= nextSnake) {
            nextSnake = now + 1200 + random.nextInt(2000);
            List<int[]> burrows = new ArrayList<>();
            for (int y = 0; y < World.HEIGHT; y++)
                for (int x = 0; x < World.WIDTH; x++)
                    if (World.tile(x, y) == 'o' && !rattling(x, y) && exit(x, y) != null)
                        burrows.add(new int[]{x, y});
            if (!burrows.isEmpty()) {
                int[] b = burrows.get(random.nextInt(burrows.size()));
                rattles.add(new long[]{b[0], b[1], now + RATTLE_MS});
                sendAll(Packet.FX, "RATTLE " + b[0] + " " + b[1] + " " + RATTLE_MS);
            }
        }
        for (long[] r : due(rattles, now)) {
            if (!Lava.running())
                return;
            int[] out = exit((int) r[0], (int) r[1]);
            if (out == null)
                continue;
            Npc s = new Npc(nextId++, "SNAKE", out[0], out[1]);
            s.expires = now + 6000 + random.nextInt(4000);
            s.nextMove = now + 500;
            npcs.add(s);
            sendAll(Packet.NPC, describe(s));
            bite(s);
        }
        long gap = Math.max(300, 470 - 8L * Lava.round());
        for (Npc s : new ArrayList<>(npcs)) {
            if (!s.kind.equals("SNAKE") || !npcs.contains(s) || !Lava.running())
                continue;
            if (now >= s.expires) {
                npcs.remove(s);
                sendAll(Packet.NPC, s.id + " GONE");
                continue;
            }
            if (now < s.nextMove)
                continue;
            s.nextMove = now + gap;
            Player prey = nearest(s.x, s.y, 9);
            char dir = prey != null && random.nextInt(10) < 7 ? toward(s, prey, false) : 0;
            if (dir == 0)
                dir = wander(s, false);
            if (dir == 0)
                continue;
            int[] v = World.delta(dir);
            s.x += v[0];
            s.y += v[1];
            s.dir = dir;
            sendAll(Packet.NPC, describe(s));
            bite(s);
        }
    }

    /* take out the warnings whose time has come */
    private static List<long[]> due(List<long[]> waiting, long now) {
        List<long[]> out = new ArrayList<>();
        for (Iterator<long[]> it = waiting.iterator(); it.hasNext(); ) {
            long[] r = it.next();
            if (now >= r[2]) {
                out.add(r);
                it.remove();
            }
        }
        return out;
    }

    private static boolean rattling(int x, int y) {
        for (long[] r : rattles)
            if (r[0] == x && r[1] == y)
                return true;
        return false;
    }

    /* a free tile next to a burrow, for its snake to come out on */
    private static int[] exit(int x, int y) {
        List<int[]> ways = new ArrayList<>();
        for (char d : "NSEW".toCharArray()) {
            int[] v = World.delta(d);
            int nx = x + v[0], ny = y + v[1];
            if (World.safe(nx, ny) && npcAt(nx, ny) == null && !Lava.hotAt(nx, ny))
                ways.add(new int[]{nx, ny});
        }
        return ways.isEmpty() ? null : ways.get(random.nextInt(ways.size()));
    }

    private static void bite(Npc s) {
        for (Player p : Main.game.playerHandler.players())
            if (Lava.playingNow(p) && p.getX() == s.x && p.getY() == s.y)
                Lava.kill(p, " was bitten by a snake!", "SNAKE");
    }

    // ------------------------------------------------------------ the volcano: eruptions

    private static void volcanoes(long now) {
        if (now >= nextEruption) {
            nextEruption = now + Math.max(1500, 4200 - 120L * Lava.round()) + random.nextInt(1500);
            List<int[]> quiet = new ArrayList<>();
            for (int y = 0; y < World.HEIGHT; y++)
                for (int x = 0; x < World.WIDTH; x++)
                    if (World.tile(x, y) == 'V' && !rumbling(x, y))
                        quiet.add(new int[]{x, y});
            if (!quiet.isEmpty()) {
                int[] v = quiet.get(random.nextInt(quiet.size()));
                rumbles.add(new long[]{v[0], v[1], now + RUMBLE_MS});
                sendAll(Packet.FX, "RUMBLE " + v[0] + " " + v[1] + " " + RUMBLE_MS);
            }
        }
        for (long[] r : due(rumbles, now))
            if (Lava.running())
                erupt((int) r[0], (int) r[1], now);
    }

    private static boolean rumbling(int x, int y) {
        for (long[] r : rumbles)
            if (r[0] == x && r[1] == y)
                return true;
        return false;
    }

    /* lava lands on a few tiles within two steps of the volcano */
    private static void erupt(int vx, int vy, long now) {
        List<int[]> around = new ArrayList<>();
        for (int y = vy - 2; y <= vy + 2; y++)
            for (int x = vx - 2; x <= vx + 2; x++)
                if (World.safe(x, y))
                    around.add(new int[]{x, y});
        Collections.shuffle(around, random);
        int n = Math.min(around.size(), Math.min(10, 4 + Lava.round() / 3));
        for (int i = 0; i < n; i++) {
            int[] t = around.get(i);
            hot.put(t[1] * World.WIDTH + t[0], now + ERUPTION_MS);
        }
        sendHot();
        for (Player p : Main.game.playerHandler.players())
            if (Lava.playingNow(p) && hotAt(p.getX(), p.getY()))
                Lava.kill(p, " was caught in the eruption!", "ERUPTION");
    }

    // ------------------------------------------------------------ the moon: aliens

    private static void aliens(long now) {
        int want = Math.max(0, (Lava.round() - 1) / 5);
        if (count("ALIEN") < want)
            land(now);
        for (Npc a : new ArrayList<>(npcs)) {
            if (!a.kind.equals("ALIEN") || !npcs.contains(a) || !Lava.running())
                continue;
            if (a.aiming) {
                if (now >= a.fireAt)
                    fire(a, now);
            } else if (now >= a.cooldown && aimAt(a, now)) {
                // aiming now; it stands still until it fires
            } else if (now >= a.nextMove) {
                a.nextMove = now + ALIEN_MS;
                Player prey = nearest(a.x, a.y, 99);
                char dir = prey != null && random.nextInt(10) < 8 ? toward(a, prey, true) : 0;
                if (dir == 0)
                    dir = wander(a, true);
                if (dir != 0) {
                    int[] v = World.delta(dir);
                    a.x += v[0];
                    a.y += v[1];
                    a.dir = dir;
                    sendAll(Packet.NPC, describe(a));
                }
            }
            // anyone right next to it gets sliced
            if (npcs.contains(a))
                for (Player p : Main.game.playerHandler.players())
                    if (Lava.playingNow(p) && Math.abs(p.getX() - a.x) <= 1 && Math.abs(p.getY() - a.y) <= 1)
                        Lava.kill(p, " got too close to an alien!", "ALIEN");
        }
    }

    /* an alien lands somewhere well away from everybody, and soon takes a shot */
    private static void land(long now) {
        List<int[]> far = new ArrayList<>();
        for (int[] t : World.ground(World.spawnX(), World.spawnY())) {
            boolean ok = npcAt(t[0], t[1]) == null;
            for (Player p : Main.game.playerHandler.players())
                if (Lava.playingNow(p) && Math.abs(p.getX() - t[0]) + Math.abs(p.getY() - t[1]) < 7)
                    ok = false;
            if (ok)
                far.add(t);
        }
        if (far.isEmpty())
            return;
        int[] t = far.get(random.nextInt(far.size()));
        Npc a = new Npc(nextId++, "ALIEN", t[0], t[1]);
        a.cooldown = now + 1500;
        a.nextMove = now + ALIEN_MS;
        npcs.add(a);
        sendAll(Packet.NPC, describe(a));
        Main.server.clientHandler.messageToPlayers(count("ALIEN") == 1 ? "An alien has landed!" : "Another alien has landed! " + count("ALIEN") + " now.");
    }

    /* someone in a straight, clear line from the alien, close enough: take aim */
    private static boolean aimAt(Npc a, long now) {
        for (char d : "NSEW".toCharArray()) {
            List<int[]> line = beam(a.x, a.y, d);
            for (int i = 0; i < line.size() && i < 12; i++)
                for (Player p : Main.game.playerHandler.players())
                    if (Lava.playingNow(p) && p.getX() == line.get(i)[0] && p.getY() == line.get(i)[1]) {
                        a.aiming = true;
                        a.aim = d;
                        a.dir = d;
                        a.fireAt = now + AIM_MS;
                        sendAll(Packet.FX, "AIM " + a.x + " " + a.y + " " + d + " " + line.size() + " " + AIM_MS);
                        return true;
                    }
        }
        return false;
    }

    private static void fire(Npc a, long now) {
        List<int[]> line = beam(a.x, a.y, a.aim);
        sendAll(Packet.FX, "ZAP " + a.x + " " + a.y + " " + a.aim + " " + line.size());
        for (int[] t : line)
            for (Player p : Main.game.playerHandler.players())
                if (Lava.playingNow(p) && p.getX() == t[0] && p.getY() == t[1])
                    Lava.kill(p, " was zapped by an alien!", "LASER");
        a.aiming = false;
        a.cooldown = now + Math.max(2200, 4200 - 60L * Lava.round());
        a.nextMove = now + 500;
    }

    /* the tiles a laser crosses, until it hits a rock or a crater */
    private static List<int[]> beam(int x, int y, char d) {
        List<int[]> out = new ArrayList<>();
        int[] v = World.delta(d);
        for (int cx = x + v[0], cy = y + v[1]; World.walkable(cx, cy); cx += v[0], cy += v[1])
            out.add(new int[]{cx, cy});
        return out;
    }

    // ------------------------------------------------------------ helpers

    private static Player nearest(int x, int y, int range) {
        Player best = null;
        int bestD = range + 1;
        for (Player p : Main.game.playerHandler.players()) {
            int d = Math.abs(p.getX() - x) + Math.abs(p.getY() - y);
            if (Lava.playingNow(p) && d < bestD) {
                best = p;
                bestD = d;
            }
        }
        return best;
    }

    /* a step toward the player that the creature can take, or 0 */
    private static char toward(Npc n, Player p, boolean alien) {
        List<Character> good = new ArrayList<>();
        int d0 = Math.abs(p.getX() - n.x) + Math.abs(p.getY() - n.y);
        for (char d : "NSEW".toCharArray()) {
            int[] v = World.delta(d);
            int nx = n.x + v[0], ny = n.y + v[1];
            if (canGo(nx, ny, alien) && Math.abs(p.getX() - nx) + Math.abs(p.getY() - ny) < d0)
                good.add(d);
        }
        return good.isEmpty() ? 0 : good.get(random.nextInt(good.size()));
    }

    private static char wander(Npc n, boolean alien) {
        List<Character> ok = new ArrayList<>();
        for (char d : "NSEW".toCharArray()) {
            int[] v = World.delta(d);
            if (canGo(n.x + v[0], n.y + v[1], alien))
                ok.add(d);
        }
        if (ok.isEmpty())
            return 0;
        if (ok.contains(n.dir) && random.nextInt(10) < 6)
            return n.dir;
        return ok.get(random.nextInt(ok.size()));
    }

    /* snakes stay on the sand and out of the lava; aliens go anywhere walkable */
    private static boolean canGo(int x, int y, boolean alien) {
        if (npcAt(x, y) != null)
            return false;
        if (alien)
            return World.walkable(x, y);
        return World.safe(x, y) && !Lava.hotAt(x, y);
    }

    private static Npc npcAt(int x, int y) {
        for (Npc n : npcs)
            if (n.x == x && n.y == y)
                return n;
        return null;
    }

    private static int count(String kind) {
        int c = 0;
        for (Npc n : npcs)
            if (n.kind.equals(kind))
                c++;
        return c;
    }

    private static String describe(Npc n) {
        return n.id + " " + n.kind + " " + n.x + " " + n.y + " " + n.dir;
    }

    private static String hotList() {
        StringBuilder b = new StringBuilder();
        for (int k : hot.keySet())
            b.append(b.length() == 0 ? "" : ";").append(k % World.WIDTH).append(',').append(k / World.WIDTH);
        return b.length() == 0 ? "NONE" : b.toString();
    }

    private static void sendHot() {
        sendAll(Packet.HOT, hotList());
    }

    private static void sendAll(String type, String data) {
        for (Player p : Main.game.playerHandler.players())
            Main.server.clientHandler.sendMessage(p.getServerID(), type, data);
    }
}
