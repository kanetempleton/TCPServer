/*
    THE FLOOR IS LAVA: what else is out to get you, world by world.
    Written by Kane Templeton, 2026.

        City     cars drive the roads all the time and shove anyone in the way.
                 Shoved toward a wall, you're crushed: the push that pins you
                 against it gives you one car step to get out of the way
        Desert   in a game, a burrow rattles, then a snake comes out and hunts;
                 touch one, or let it touch you, and it bites
        Volcano  in a game, a volcano rumbles, then erupts, dropping lava on a few
                 tiles around it. The lava stays for 3 rounds, then hardens into
                 stone nobody can walk on for 3 more, then crumbles.
        Moon     from round 6, an alien lands, and another every five rounds.
                 They walk toward you and slice you if you get next to them.
                 When you're in a straight line with one, it aims and then
                 fires a laser down that line.

    (Ice and the lava rivers are part of the map: see World.java.)

    Runs on the server thread with everything else.

    Packets it sends:
        NPC <id> <npc id> CAR|SNAKE|ALIEN <x> <y> <N|S|E|W>    appeared or moved
        NPC <id> <npc id> GONE
        FX  <id> RUMBLE <x> <y> <ms> <tiles>         this volcano erupts in ms, and its lava lands on these tiles
        FX  <id> RATTLE <x> <y> <ms>                 a snake comes out of this burrow in ms
        FX  <id> AIM <x> <y> <dir> <length> <ms>     an alien at x,y fires this way in ms
        FX  <id> ZAP <x> <y> <dir> <length>          ...and fires
        HOT <id> <lava> <stone>                      where an eruption's lava is (it stays 3 rounds), and where
                                                     it has hardened into stone (3 more rounds); each
                                                     x,y;x,y;... or NONE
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
    final Room room;

    Hazards(Room room) {
        this.room = room;
    }


    static class Npc {
        final int id;
        final String kind;
        int x, y;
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
    public static final long RUMBLE_MS = 1700, RATTLE_MS = 1300;

    private final List<Npc> npcs = new ArrayList<>();
    private int nextId = 1;
    private final Random random = new Random();

    private final List<long[]> rumbles = new ArrayList<>();   // {x, y, erupts at}
    private final Map<Integer, List<int[]>> landing = new HashMap<>();   // volcano y * WIDTH + x -> where its lava will land
    private final List<long[]> rattles = new ArrayList<>();   // {x, y, snake out at}
    private final Map<Integer, Integer> hot = new HashMap<>();     // eruption lava: y * WIDTH + x -> the round it hardens
    private final Map<Integer, Integer> stone = new HashMap<>();   // ...then stone: y * WIDTH + x -> the round it crumbles
    public static final int LAVA_ROUNDS = 3, STONE_ROUNDS = 3;
    private long nextEruption, nextSnake, nextCar;

    // ------------------------------------------------------------ the game's hooks

    /** a new world: nothing carries over */
    public void reset() {
        for (Npc n : npcs)
            sendAll(Packet.NPC, n.id + " GONE");
        npcs.clear();
        rumbles.clear();
        landing.clear();
        rattles.clear();
        if (!hot.isEmpty() || !stone.isEmpty()) {
            hot.clear();
            stone.clear();
            sendHot();
        }
    }

    public void gameStarted(long now) {
        nextEruption = now + 3000;
        nextSnake = now + 2500;
    }

    /** the game is over: the snakes go home, the aliens leave, the volcanoes settle. The cars keep driving. */
    public void gameEnded() {
        for (Iterator<Npc> it = npcs.iterator(); it.hasNext(); ) {
            Npc n = it.next();
            if (!n.kind.equals("CAR")) {
                sendAll(Packet.NPC, n.id + " GONE");
                it.remove();
            }
        }
        rumbles.clear();
        landing.clear();
        rattles.clear();
        if (!hot.isEmpty() || !stone.isEmpty()) {
            hot.clear();
            stone.clear();
            sendHot();
        }
    }

    /** a new round: eruption lava that has been down 3 rounds hardens into stone, and stone 3 rounds old crumbles */
    public void roundStarted(int round) {
        boolean changed = false;
        for (Iterator<Map.Entry<Integer, Integer>> it = stone.entrySet().iterator(); it.hasNext(); )
            if (it.next().getValue() <= round) {
                it.remove();
                changed = true;
            }
        for (Iterator<Map.Entry<Integer, Integer>> it = hot.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Integer, Integer> e = it.next();
            if (e.getValue() <= round) {
                stone.put(e.getKey(), round + STONE_ROUNDS);
                it.remove();
                changed = true;
            }
        }
        if (changed)
            sendHot();
    }

    /** hardened lava: nobody can walk here */
    public boolean stoneAt(int x, int y) {
        return stone.containsKey(y * World.WIDTH + x);
    }

    /** a car is in the way: nobody walks into one */
    public boolean blocks(int x, int y) {
        for (Npc n : npcs)
            if (n.kind.equals("CAR") && n.x == x && n.y == y)
                return true;
        return false;
    }

    public boolean hotAt(int x, int y) {
        return hot.containsKey(y * World.WIDTH + x);
    }

    /** someone logged in: show them what's out there */
    public void joined(Player P) {
        long now = System.currentTimeMillis();
        int me = P.getServerID();
        for (Npc n : npcs)
            Main.server.clientHandler.sendMessage(me, Packet.NPC, describe(n));
        for (long[] r : rumbles)
            Main.server.clientHandler.sendMessage(me, Packet.FX, "RUMBLE " + r[0] + " " + r[1] + " " + Math.max(0, r[2] - now) + " " + tiles(landing.get((int) (r[1] * World.WIDTH + r[0]))));
        if (!hot.isEmpty() || !stone.isEmpty())
            Main.server.clientHandler.sendMessage(me, Packet.HOT, hotList());
    }

    /** a living player stepped (or slid, or was shoved) onto a tile */
    public void arrived(Player P) {
        int x = P.getX(), y = P.getY();
        if (hotAt(x, y)) {
            room.lava.kill(P, " walked into the lava!", "LAVA");
            return;
        }
        for (Npc n : npcs) {
            if (n.kind.equals("SNAKE") && n.x == x && n.y == y) {
                room.lava.kill(P, " stepped on a snake!", "SNAKE");
                return;
            }
            if (n.kind.equals("ALIEN") && Math.abs(n.x - x) + Math.abs(n.y - y) <= 1) {   // right next to it: same tile or a side, not a corner
                room.lava.kill(P, " got too close to an alien!", "ALIEN");
                return;
            }
        }
    }

    // ------------------------------------------------------------ the clock

    public void tick(long now) {
        switch (room.world.current()) {
            case Worlds.CITY: cars(now); break;
            case Worlds.DESERT: if (room.lava.running()) snakes(now); break;
            case Worlds.VOLCANO: if (room.lava.running()) volcanoes(now); break;
            case Worlds.MOON: if (room.lava.running()) aliens(now); break;
            default:
        }
    }

    // ------------------------------------------------------------ the city: cars

    private void cars(long now) {
        int want = room.lava.running() ? Math.min(8, 3 + room.lava.round() / 3) : 3;
        if (count("CAR") < want && now >= nextCar) {
            nextCar = now + 1500;
            List<int[]> road = new ArrayList<>();
            for (int y = 0; y < World.HEIGHT; y++)
                for (int x = 0; x < World.WIDTH; x++)
                    if (lane(room.world.tile(x, y)) != 0 && npcAt(x, y) == null && room.world.solidAt(x, y, null) == null)
                        road.add(new int[]{x, y});
            if (!road.isEmpty()) {
                int[] t = road.get(random.nextInt(road.size()));
                Npc car = new Npc(nextId++, "CAR", t[0], t[1]);
                car.dir = lane(room.world.tile(t[0], t[1]));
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

    /* the way a lane goes: < > ^ v; 0 for anything else */
    private static char lane(char t) {
        switch (t) {
            case '<': return 'W';
            case '>': return 'E';
            case '^': return 'N';
            case 'v': return 'S';
            default: return 0;
        }
    }

    /* the ways a car may leave this tile. A lane goes one way; a crossing lets it carry on along either
       road it belongs to (the way that road's lane goes); at the end of a road it swings into the other lane */
    private List<Character> ways(int x, int y) {
        List<Character> ways = new ArrayList<>();
        char t = room.world.tile(x, y);
        if (lane(t) != 0)
            ways.add(lane(t));
        else if (t == '+') {
            for (char d : "EW".toCharArray()) {        // along the row to the nearest lane: the road across
                int[] v = World.delta(d);
                int cx = x;
                while (room.world.tile(cx, y) == '+')
                    cx += v[0];
                char l = lane(room.world.tile(cx, y));
                if ((l == 'E' || l == 'W') && !ways.contains(l))
                    ways.add(l);
            }
            for (char d : "NS".toCharArray()) {        // along the column: the road up and down
                int[] v = World.delta(d);
                int cy = y;
                while (room.world.tile(x, cy) == '+')
                    cy += v[1];
                char l = lane(room.world.tile(x, cy));
                if ((l == 'N' || l == 'S') && !ways.contains(l))
                    ways.add(l);
            }
        }
        List<Character> open = new ArrayList<>();
        for (char d : ways) {
            int[] v = World.delta(d);
            if (World.road(room.world.tile(x + v[0], y + v[1])))
                open.add(d);
        }
        if (open.isEmpty() && !ways.isEmpty())        // the end of the road: into the lane beside, going back
            for (char d : "NSEW".toCharArray()) {
                int[] v = World.delta(d);
                if (d != ways.get(0) && d != World.opposite(ways.get(0)) && World.road(room.world.tile(x + v[0], y + v[1])))
                    open.add(d);
            }
        return open;
    }

    /* along its lane, turning at crossings now and then. Lanes go one way, so cars never meet head on */
    private void drive(Npc car) {
        List<Character> ways = ways(car.x, car.y);
        if (ways.isEmpty())
            return;
        List<Character> order = new ArrayList<>(ways);
        Collections.shuffle(order, random);
        if (ways.contains(car.dir) && random.nextInt(10) < 7) {   // usually straight on
            order.remove((Character) car.dir);
            order.add(0, car.dir);
        }
        for (char dir : order) {                     // the first way that's clear
            int[] v = World.delta(dir);
            int nx = car.x + v[0], ny = car.y + v[1];
            if (npcAt(nx, ny) != null)
                continue;                            // another car: wait behind it, or go another way
            Player p = room.world.solidAt(nx, ny, null);
            if (p != null && !room.world.shove(p, dir)) {
                int[] w = World.delta(dir);
                if (room.lava.playingNow(p) && !room.world.walkable(p.getX() + w[0], p.getY() + w[1]))
                    room.lava.kill(p, " was crushed by a car!", "CAR");   // pinned against a wall: the car keeps coming
                else
                    continue;                        // someone in the way it can't shove (another player): try another way
            }
            car.dir = dir;
            car.x = nx;
            car.y = ny;
            sendAll(Packet.NPC, describe(car));
            return;
        }
    }

    // ------------------------------------------------------------ the desert: snakes

    private void snakes(long now) {
        int want = Math.min(6, 1 + room.lava.round() / 3);
        if (count("SNAKE") + rattles.size() < want && now >= nextSnake) {
            nextSnake = now + 1200 + random.nextInt(2000);
            List<int[]> burrows = new ArrayList<>();
            for (int y = 0; y < World.HEIGHT; y++)
                for (int x = 0; x < World.WIDTH; x++)
                    if (room.world.tile(x, y) == 'o' && !rattling(x, y) && exit(x, y) != null)
                        burrows.add(new int[]{x, y});
            if (!burrows.isEmpty()) {
                int[] b = burrows.get(random.nextInt(burrows.size()));
                rattles.add(new long[]{b[0], b[1], now + RATTLE_MS});
                sendAll(Packet.FX, "RATTLE " + b[0] + " " + b[1] + " " + RATTLE_MS);
            }
        }
        for (long[] r : due(rattles, now)) {
            if (!room.lava.running())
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
        long gap = Math.max(300, 470 - 8L * room.lava.round());
        for (Npc s : new ArrayList<>(npcs)) {
            if (!s.kind.equals("SNAKE") || !npcs.contains(s) || !room.lava.running())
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
    private List<long[]> due(List<long[]> waiting, long now) {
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

    private boolean rattling(int x, int y) {
        for (long[] r : rattles)
            if (r[0] == x && r[1] == y)
                return true;
        return false;
    }

    /* a free tile next to a burrow, for its snake to come out on */
    private int[] exit(int x, int y) {
        List<int[]> ways = new ArrayList<>();
        for (char d : "NSEW".toCharArray()) {
            int[] v = World.delta(d);
            int nx = x + v[0], ny = y + v[1];
            if (room.world.safe(nx, ny) && npcAt(nx, ny) == null && !room.lava.hotAt(nx, ny))
                ways.add(new int[]{nx, ny});
        }
        return ways.isEmpty() ? null : ways.get(random.nextInt(ways.size()));
    }

    private void bite(Npc s) {
        for (Player p : room.players())
            if (room.lava.playingNow(p) && p.getX() == s.x && p.getY() == s.y)
                room.lava.kill(p, " was bitten by a snake!", "SNAKE");
    }

    // ------------------------------------------------------------ the volcano: eruptions

    private void volcanoes(long now) {
        if (now >= nextEruption) {
            nextEruption = now + Math.max(3000, 6500 - 150L * room.lava.round()) + random.nextInt(2500);   // the lava lasts, so not too often
            List<int[]> quiet = new ArrayList<>();
            for (int y = 0; y < World.HEIGHT; y++)
                for (int x = 0; x < World.WIDTH; x++)
                    if (room.world.tile(x, y) == 'V' && !rumbling(x, y))
                        quiet.add(new int[]{x, y});
            if (!quiet.isEmpty()) {
                int[] v = quiet.get(random.nextInt(quiet.size()));
                rumbles.add(new long[]{v[0], v[1], now + RUMBLE_MS});
                List<int[]> where = target(v[0], v[1]);   // decided now, and shown with the warning
                landing.put(v[1] * World.WIDTH + v[0], where);
                sendAll(Packet.FX, "RUMBLE " + v[0] + " " + v[1] + " " + RUMBLE_MS + " " + tiles(where));
            }
        }
        for (long[] r : due(rumbles, now))
            if (room.lava.running())
                erupt((int) r[0], (int) r[1], now);
    }

    private boolean rumbling(int x, int y) {
        for (long[] r : rumbles)
            if (r[0] == x && r[1] == y)
                return true;
        return false;
    }

    /* where a rumbling volcano's lava will land: a few tiles within two steps of it */
    private List<int[]> target(int vx, int vy) {
        List<int[]> around = new ArrayList<>();
        for (int y = vy - 2; y <= vy + 2; y++)
            for (int x = vx - 2; x <= vx + 2; x++)
                if (room.world.safe(x, y))
                    around.add(new int[]{x, y});
        Collections.shuffle(around, random);
        int n = Math.min(around.size(), Math.min(7, 3 + room.lava.round() / 4));
        return new ArrayList<>(around.subList(0, n));
    }

    /* the lava lands where the warning showed, and stays for 3 rounds */
    private void erupt(int vx, int vy, long now) {
        List<int[]> where = landing.remove(vy * World.WIDTH + vx);
        if (where == null)
            return;
        for (int[] t : where)
            if (room.world.safe(t[0], t[1]))
                hot.put(t[1] * World.WIDTH + t[0], room.lava.round() + LAVA_ROUNDS);
        sendHot();
        for (Player p : room.players())
            if (room.lava.playingNow(p) && hotAt(p.getX(), p.getY()))
                room.lava.kill(p, " was caught in the eruption!", "ERUPTION");
    }

    // ------------------------------------------------------------ the moon: aliens

    private void aliens(long now) {
        int want = Math.max(0, (room.lava.round() - 1) / 5);
        if (count("ALIEN") < want)
            land(now);
        for (Npc a : new ArrayList<>(npcs)) {
            if (!a.kind.equals("ALIEN") || !npcs.contains(a) || !room.lava.running())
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
            // anyone right next to it (sharing a side) gets sliced
            if (npcs.contains(a))
                for (Player p : room.players())
                    if (room.lava.playingNow(p) && Math.abs(p.getX() - a.x) + Math.abs(p.getY() - a.y) <= 1)   // a side, not a corner
                        room.lava.kill(p, " got too close to an alien!", "ALIEN");
        }
    }

    /* an alien lands somewhere well away from everybody, and soon takes a shot */
    private void land(long now) {
        List<int[]> far = new ArrayList<>();
        for (int[] t : room.world.ground(room.world.spawnX(), room.world.spawnY())) {
            boolean ok = npcAt(t[0], t[1]) == null;
            for (Player p : room.players())
                if (room.lava.playingNow(p) && Math.abs(p.getX() - t[0]) + Math.abs(p.getY() - t[1]) < 7)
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
        room.message(count("ALIEN") == 1 ? "An alien has landed!" : "Another alien has landed! " + count("ALIEN") + " now.");
    }

    /* someone in a straight, clear line from the alien, close enough: take aim */
    private boolean aimAt(Npc a, long now) {
        for (char d : "NSEW".toCharArray()) {
            List<int[]> line = beam(a.x, a.y, d);
            for (int i = 0; i < line.size() && i < 12; i++)
                for (Player p : room.players())
                    if (room.lava.playingNow(p) && p.getX() == line.get(i)[0] && p.getY() == line.get(i)[1]) {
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

    private void fire(Npc a, long now) {
        List<int[]> line = beam(a.x, a.y, a.aim);
        sendAll(Packet.FX, "ZAP " + a.x + " " + a.y + " " + a.aim + " " + line.size());
        for (int[] t : line)
            for (Player p : room.players())
                if (room.lava.playingNow(p) && p.getX() == t[0] && p.getY() == t[1])
                    room.lava.kill(p, " was zapped by an alien!", "LASER");
        a.aiming = false;
        a.cooldown = now + Math.max(2200, 4200 - 60L * room.lava.round());
        a.nextMove = now + 500;
    }

    /* the tiles a laser crosses, until it hits a rock or a crater */
    private List<int[]> beam(int x, int y, char d) {
        List<int[]> out = new ArrayList<>();
        int[] v = World.delta(d);
        for (int cx = x + v[0], cy = y + v[1]; room.world.walkable(cx, cy); cx += v[0], cy += v[1])
            out.add(new int[]{cx, cy});
        return out;
    }

    // ------------------------------------------------------------ helpers

    private Player nearest(int x, int y, int range) {
        Player best = null;
        int bestD = range + 1;
        for (Player p : room.players()) {
            int d = Math.abs(p.getX() - x) + Math.abs(p.getY() - y);
            if (room.lava.playingNow(p) && d < bestD) {
                best = p;
                bestD = d;
            }
        }
        return best;
    }

    /* a step toward the player that the creature can take, or 0 */
    private char toward(Npc n, Player p, boolean alien) {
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

    private char wander(Npc n, boolean alien) {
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
    private boolean canGo(int x, int y, boolean alien) {
        if (npcAt(x, y) != null)
            return false;
        if (alien)
            return room.world.walkable(x, y);
        return room.world.safe(x, y) && !room.lava.hotAt(x, y);
    }

    private Npc npcAt(int x, int y) {
        for (Npc n : npcs)
            if (n.x == x && n.y == y)
                return n;
        return null;
    }

    private int count(String kind) {
        int c = 0;
        for (Npc n : npcs)
            if (n.kind.equals(kind))
                c++;
        return c;
    }

    private String describe(Npc n) {
        return n.id + " " + n.kind + " " + n.x + " " + n.y + " " + n.dir;
    }

    /* "<lava tiles> <stone tiles>", each x,y;x,y;... or NONE */
    private String hotList() {
        return tiles(hot.keySet()) + " " + tiles(stone.keySet());
    }

    private static String tiles(List<int[]> list) {
        StringBuilder b = new StringBuilder();
        if (list != null)
            for (int[] t : list)
                b.append(b.length() == 0 ? "" : ";").append(t[0]).append(',').append(t[1]);
        return b.length() == 0 ? "NONE" : b.toString();
    }

    private static String tiles(Iterable<Integer> keys) {
        StringBuilder b = new StringBuilder();
        for (int k : keys)
            b.append(b.length() == 0 ? "" : ";").append(k % World.WIDTH).append(',').append(k / World.WIDTH);
        return b.length() == 0 ? "NONE" : b.toString();
    }

    private void sendHot() {
        sendAll(Packet.HOT, hotList());
    }

    private void sendAll(String type, String data) {
        for (Player p : room.players())
            Main.server.clientHandler.sendMessage(p.getServerID(), type, data);
    }
}
