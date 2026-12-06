/*
    THE FLOOR IS LAVA: what else is out to get you, world by world.
    Written by Kane Templeton, 2026.

        City     cars drive the roads all the time and shove anyone in the way.
                 Shoved toward a wall, you're crushed: the push that pins you
                 against it gives you one car step to get out of the way.
                 In a game, from round 2, muggers come out of the buildings and
                 walk the sidewalks; one that catches you stabs you.
                 (Every round's lava also fills a whole block of sidewalk: Lava.java.)
        Desert   in a game, a burrow rattles, then a snake comes out and hunts;
                 touch one, or let it touch you, and it bites. Snakes swim.
                 The heat dries you out, faster every round: stand in the water
                 to drink, or die of thirst.
        Volcano  in a game, a volcano rumbles, then erupts, dropping lava on a few
                 tiles around it. The lava stays for 6 rounds, then hardens into
                 stone nobody can walk on for 3 more, then crumbles.
        Moon     from round 3, an alien lands, and another every three rounds.
                 They walk toward you and slice you if you get next to them.
                 When you're in a straight line with one, it aims and, half a
                 second later, fires a laser down that line.
                 From round 3, blasters turn up: walk over one to pick it up, and
                 FIRE shoots the way you last walked. An alien takes 5 shots.
                 From round 3, UFOs fly over anything. One that gets over you
                 beams you up: press MASH 50 times in 10 seconds or you're gone.
                 On rounds 10, 20, 30... the Overlord lands: a boss with a health
                 bar, a four-way laser, a ground slam, and aliens it calls down.
                 (On a round that's both, both come.)

    (Ice and the lava rivers are part of the map: see World.java.)

    Runs on the server thread with everything else.

    Packets it sends:
        NPC <id> <npc id> CAR|SNAKE|UFO|MUGGER <x> <y> <N|S|E|W>   appeared or moved
        NPC <id> <npc id> ALIEN <x> <y> <dir> <hp> <max hp>       an alien
        NPC <id> <npc id> BLASTER <x> <y> <dir> <shots>           a blaster lying on the ground
        NPC <id> <npc id> BOSS <x> <y> <dir> <hp> <max hp>        the Overlord
        NPC <id> <npc id> GONE
        FX  <id> RUMBLE <x> <y> <ms> <tiles>         this volcano erupts in ms, and its lava lands on these tiles
        FX  <id> RATTLE <x> <y> <ms>                 a snake comes out of this burrow in ms
        FX  <id> AIM <x> <y> <dir> <length> <ms>     an alien at x,y fires this way in ms
        FX  <id> ZAP <x> <y> <dir> <length>          ...and fires
        FX  <id> SHOT <x> <y> <dir> <length>         a player's blaster shot
        FX  <id> HIT <x> <y>                         ...and what it hit
        FX  <id> BEAM <player id> <ufo id> <ms> <presses>   a UFO is beaming this player up: escape in ms
        FX  <id> MASH <player id> <presses so far>
        FX  <id> FREE <player id>                    the beam let go (they broke free, or are gone)
        FX  <id> SLAM <x> <y> <radius> <ms>          the Overlord's ground slam lands in ms...
        FX  <id> BOOM <x> <y> <radius>               ...now
        AMMO <id> <shots>                            your blaster's shots (to you only)
        WATER <id> <0-100>                           how much water you have left, in the desert (to you only)

    Packets it reads:
        FIRE <id>                                    fire your blaster
        MASH <id>                                    one press toward breaking out of a UFO's beam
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
        int hp, maxHp, shots, target;                // the Overlord's health; a blaster's shots; who a UFO is after
        long slamAt, slamNext, summonNext;           // the Overlord's slam and its call for aliens

        Npc(int id, String kind, int x, int y) {
            this.id = id;
            this.kind = kind;
            this.x = x;
            this.y = y;
        }
    }

    public static final long CAR_MS = 260, ALIEN_MS = 650, AIM_MS = 500;   // aliens aimed for a second before 2026-12
    public static final long RUMBLE_MS = 1700, RATTLE_MS = 1300;
    public static final long MUGGER_MS = 330;          // a mugger's step: a third of your speed, so you can outrun one
    public static final int ALIEN_HP = 5;

    private final List<Npc> npcs = new ArrayList<>();
    private int nextId = 1;
    private final Random random = new Random();

    private final List<long[]> rumbles = new ArrayList<>();   // {x, y, erupts at}
    private final Map<Integer, List<int[]>> landing = new HashMap<>();   // volcano y * WIDTH + x -> where its lava will land
    private final List<long[]> rattles = new ArrayList<>();   // {x, y, snake out at}
    private final Map<Integer, Integer> hot = new HashMap<>();     // eruption lava: y * WIDTH + x -> the round it hardens
    private final Map<Integer, Integer> stone = new HashMap<>();   // ...then stone: y * WIDTH + x -> the round it crumbles
    public static final int LAVA_ROUNDS = 6, STONE_ROUNDS = 3;   // the lava stayed 3 rounds before 2026-12
    private long nextEruption, nextSnake, nextCar, nextMugger, lastThirst;

    // ------------------------------------------------------------ the game's hooks

    /** a new world: nothing carries over */
    public void reset() {
        for (Npc n : npcs)
            sendAll(Packet.NPC, n.id + " GONE");
        npcs.clear();
        rumbles.clear();
        landing.clear();
        rattles.clear();
        disarm();
        if (!hot.isEmpty() || !stone.isEmpty()) {
            hot.clear();
            stone.clear();
            sendHot();
        }
    }

    public void gameStarted(long now) {
        nextEruption = now + 3000;
        nextSnake = now + 2500;
        nextBlaster = now + 2000;
        nextUfo = now + (UFO_EVERY > 0 ? UFO_EVERY : 6000 + random.nextInt(6000));
        nextLanding = 0;
        nextMugger = now + 4000;
        lastThirst = now;
        for (Player p : room.players()) {           // everyone starts the game with a full canteen
            p.water = 100;
            p.waterSent = -1;
            if (room.world.current() == Worlds.DESERT)
                sendWater(p);
        }
        disarm();
    }

    /* nobody keeps a blaster, or stays in a beam, from one game (or world) to the next */
    private void disarm() {
        for (Player p : room.players()) {
            if (p.abductedBy != 0) {
                p.abductedBy = 0;
                sendAll(Packet.FX, "FREE " + p.getGameID());
            }
            if (p.ammo != 0) {
                p.ammo = 0;
                Main.server.clientHandler.sendMessage(p.getServerID(), Packet.AMMO, "0");
            }
        }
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
        disarm();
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
        if (room.world.current() == Worlds.MOON && round > 0 && round % 10 == 0)
            bossArrives(System.currentTimeMillis(), round);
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
        for (Player p : room.players())
            if (p.abductedBy != 0)
                Main.server.clientHandler.sendMessage(me, Packet.FX, "BEAM " + p.getGameID() + " " + p.abductedBy + " " + Math.max(0, p.abductEnds - now) + " " + ESCAPE_PRESSES);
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
            if (n.kind.equals("MUGGER") && n.x == x && n.y == y) {
                room.lava.kill(P, " walked into a mugger and got stabbed!", "MUGGER");
                return;
            }
            if (n.kind.equals("ALIEN") && Math.abs(n.x - x) + Math.abs(n.y - y) <= 1) {   // right next to it: same tile or a side, not a corner
                room.lava.kill(P, " got too close to an alien!", "ALIEN");
                return;
            }
            if (n.kind.equals("BOSS") && Math.abs(n.x - x) + Math.abs(n.y - y) <= 1) {
                room.lava.kill(P, " was torn apart by the Overlord!", "BOSS");
                return;
            }
        }
        Npc b = npcAt(x, y);
        if (b != null && b.kind.equals("BLASTER")) {   // a blaster: its shots are yours
            P.ammo += b.shots;
            Main.server.clientHandler.sendMessage(P.getServerID(), Packet.AMMO, "" + P.ammo);
            Main.server.clientHandler.sendText(P.getServerID(), "Blaster! " + b.shots + " shots (" + P.ammo + " in all). SPACE or FIRE shoots the way you're facing.");
            gone(b);
        }
    }

    // ------------------------------------------------------------ the clock

    public void tick(long now) {
        switch (room.world.current()) {
            case Worlds.CITY: cars(now); if (room.lava.running()) muggers(now); break;
            case Worlds.DESERT: if (room.lava.running()) { snakes(now); thirst(now); } break;
            case Worlds.VOLCANO: if (room.lava.running()) volcanoes(now); break;
            case Worlds.MOON: if (room.lava.running()) moon(now); break;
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

    // ------------------------------------------------------------ the city: muggers

    /* from round 2, muggers step out of the buildings, walk the sidewalks after whoever's nearest, and stab anyone they
       catch. They're a third of your speed. After a while each one goes back inside; the lava gets any it walks into. */
    private void muggers(long now) {
        int round = room.lava.round();
        int want = round < 2 ? 0 : Math.min(4, 1 + round / 5);
        if (count("MUGGER") < want && now >= nextMugger) {
            nextMugger = now + 3000 + random.nextInt(4000);
            List<int[]> doors = new ArrayList<>();
            for (int y = 1; y < World.HEIGHT - 1; y++)
                for (int x = 1; x < World.WIDTH - 1; x++) {
                    if (!sidewalk(x, y) || npcAt(x, y) != null || room.world.solidAt(x, y, null) != null || nearest(x, y, 3) != null)
                        continue;
                    for (char d : "NSEW".toCharArray()) {
                        int[] v = World.delta(d);
                        int bx = x + v[0], by = y + v[1];
                        if (room.world.tile(bx, by) == '#' && bx > 0 && by > 0 && bx < World.WIDTH - 1 && by < World.HEIGHT - 1) {
                            doors.add(new int[]{x, y, d});
                            break;
                        }
                    }
                }
            if (!doors.isEmpty()) {
                int[] t = doors.get(random.nextInt(doors.size()));
                Npc m = new Npc(nextId++, "MUGGER", t[0], t[1]);
                m.dir = World.opposite((char) t[2]);   // stepping out, away from the building
                m.expires = now + 14000 + random.nextInt(8000);
                m.nextMove = now + 700;
                npcs.add(m);
                sendAll(Packet.NPC, describe(m));
                room.message("A mugger comes out of a building!");
            }
        }
        for (Npc m : new ArrayList<>(npcs)) {
            if (!m.kind.equals("MUGGER") || !npcs.contains(m) || !room.lava.running())
                continue;
            if (room.lava.hotAt(m.x, m.y) || now >= m.expires) {   // caught by the lava, or done for now
                gone(m);
                continue;
            }
            if (now < m.nextMove)
                continue;
            m.nextMove = now + MUGGER_MS;
            Player prey = nearest(m.x, m.y, 10);
            char dir = prey != null && random.nextInt(10) < 8 ? towardOn(m, prey) : 0;
            if (dir == 0)
                dir = wanderOn(m);
            if (dir == 0)
                continue;
            step(m, dir);
            for (Player p : room.players())
                if (room.lava.playingNow(p) && p.getX() == m.x && p.getY() == m.y)
                    room.lava.kill(p, " was stabbed by a mugger!", "MUGGER");
        }
    }

    /* the city's sidewalk: pavement, not road, not a building, not lava */
    private boolean sidewalk(int x, int y) {
        return room.world.current() == Worlds.CITY && room.world.tile(x, y) == '.' && !room.lava.hotAt(x, y);
    }

    private boolean muggerCan(int x, int y) {
        return sidewalk(x, y) && (npcAt(x, y) == null);
    }

    private char towardOn(Npc m, Player p) {
        List<Character> good = new ArrayList<>();
        int d0 = Math.abs(p.getX() - m.x) + Math.abs(p.getY() - m.y);
        for (char d : "NSEW".toCharArray()) {
            int[] v = World.delta(d);
            int nx = m.x + v[0], ny = m.y + v[1];
            if (muggerCan(nx, ny) && Math.abs(p.getX() - nx) + Math.abs(p.getY() - ny) < d0)
                good.add(d);
        }
        return good.isEmpty() ? 0 : good.get(random.nextInt(good.size()));
    }

    private char wanderOn(Npc m) {
        List<Character> ok = new ArrayList<>();
        for (char d : "NSEW".toCharArray()) {
            int[] v = World.delta(d);
            if (muggerCan(m.x + v[0], m.y + v[1]))
                ok.add(d);
        }
        if (ok.isEmpty())
            return 0;
        if (ok.contains(m.dir) && random.nextInt(10) < 6)
            return m.dir;
        return ok.get(random.nextInt(ok.size()));
    }

    // ------------------------------------------------------------ the desert: thirst

    /* the heat dries you out, faster every round: a full canteen lasts 45 seconds in round 1, down to 15 from
       round 21. Standing in the water fills it back up, from empty in two and a half seconds. At 0 you die. */
    private void thirst(long now) {
        double secs = (now - lastThirst) / 1000.0;
        lastThirst = now;
        if (secs <= 0 || secs > 2)
            return;
        double lasts = THIRST_SECS > 0 ? THIRST_SECS : Math.max(15, 45 - 1.5 * (room.lava.round() - 1));
        for (Player p : room.players()) {
            if (!room.lava.playingNow(p))
                continue;
            double was = p.water;
            if (room.world.water(p.getX(), p.getY()))
                p.water = Math.min(100, p.water + 40 * secs);
            else
                p.water = Math.max(0, p.water - 100 * secs / lasts);
            if (was >= 30 && p.water < 30)
                Main.server.clientHandler.sendText(p.getServerID(), "You're getting thirsty! Find water and stand in it to drink.");
            if (p.water <= 0) {
                room.lava.kill(p, " died of thirst!", "THIRST");
                continue;
            }
            sendWater(p);
        }
    }

    private void sendWater(Player p) {
        int level = (int) Math.ceil(p.water);
        if (level != p.waterSent) {
            p.waterSent = level;
            Main.server.clientHandler.sendMessage(p.getServerID(), Packet.WATER, "" + level);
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
            nextEruption = now + Math.max(2500, 5500 - 150L * room.lava.round()) + random.nextInt(2500);   // the lava lasts, so not too often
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

    /* the lava lands where the warning showed, and stays for 6 rounds */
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

    // ------------------------------------------------------------ the moon
    //
    // Aliens land from round 3, one more every 3 rounds, and each takes 5 shots. Blasters lie around from round 3: walk
    // over one to pick it up (its shots add to yours) and FIRE shoots the way you last walked, hitting the first alien in
    // the way. UFOs fly over anything from round 3, and one that gets over you beams you up: 50 presses of MASH in 10
    // seconds or you're gone. On rounds 10, 20, 30... the Overlord lands.

    public static final long BLASTER_MS = 8000;      // a blaster turns up this often (at most 3 lying around)
    public static final long FIRE_GAP_MS = 220;      // fastest you can fire
    public static final int SHOT_RANGE = 14;
    public static final long UFO_MS = 420, UFO_LIFE_MS = 25000;
    public static final long ABDUCT_MS = 10000;
    public static final int ESCAPE_PRESSES = 50;
    public static final long MASH_GAP_MS = 35;       // presses closer together than this don't count
    public static final long BOSS_MS = 420, BOSS_AIM_MS = 750, SLAM_MS = 1000;
    public static final int SLAM_RADIUS = 2, MAX_ALIENS = 6;

    private long nextBlaster, nextUfo, nextLanding;
    private static final long UFO_EVERY = Long.getLong("moon.ufoEvery", 0);   // for testing: a UFO this often, for sure
    private static final long THIRST_SECS = Long.getLong("desert.thirstSecs", 0);   // for testing: how long a full canteen lasts

    private void moon(long now) {
        int round = room.lava.round();
        // aliens: one on round 3, two on round 6, ... (a killed one is replaced a little later)
        int want = Math.min(MAX_ALIENS, round / 3);
        if (count("ALIEN") < want && now >= nextLanding)
            land(now, null);
        // blasters
        if (round >= 3 && now >= nextBlaster) {
            nextBlaster = now + BLASTER_MS + random.nextInt(4000);
            if (count("BLASTER") < 3)
                dropBlaster(null, 5 + random.nextInt(8));
        }
        // UFOs: at random, from round 3; more of them later on
        if (round >= 3 && now >= nextUfo) {
            nextUfo = now + (UFO_EVERY > 0 ? UFO_EVERY : 9000 + random.nextInt(14000));
            if (count("UFO") < 1 + round / 15 && (UFO_EVERY > 0 || random.nextInt(3) > 0))
                ufoArrives(now);
        }
        for (Npc a : new ArrayList<>(npcs)) {
            if (!npcs.contains(a) || !room.lava.running())
                continue;
            if (a.kind.equals("ALIEN"))
                alien(a, now);
            else if (a.kind.equals("UFO"))
                ufo(a, now);
            else if (a.kind.equals("BOSS"))
                boss(a, now);
        }
        // a beam that has run out of time takes its victim
        for (Player p : room.players())
            if (p.abductedBy != 0 && now >= p.abductEnds && room.lava.playingNow(p))
                room.lava.kill(p, " was abducted by a UFO!", "UFO");
    }

    // ---- aliens

    private void alien(Npc a, long now) {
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
            step(a, dir);
        }
        slice(a, " got too close to an alien!", "ALIEN");
    }

    /* anyone right next to it (sharing a side, not a corner) gets sliced */
    private void slice(Npc a, String how, String cause) {
        if (npcs.contains(a))
            for (Player p : room.players())
                if (room.lava.playingNow(p) && Math.abs(p.getX() - a.x) + Math.abs(p.getY() - a.y) <= 1)
                    room.lava.kill(p, how, cause);
    }

    private void step(Npc n, char dir) {
        if (dir == 0)
            return;
        int[] v = World.delta(dir);
        n.x += v[0];
        n.y += v[1];
        n.dir = dir;
        sendAll(Packet.NPC, describe(n));
    }

    /* an alien lands somewhere well away from everybody (or, called down by the Overlord, next to it), and soon takes a shot */
    private void land(long now, Npc near) {
        List<int[]> spots = new ArrayList<>();
        for (int[] t : room.world.ground(room.world.spawnX(), room.world.spawnY())) {
            boolean ok = npcAt(t[0], t[1]) == null;
            if (near != null && Math.abs(near.x - t[0]) + Math.abs(near.y - t[1]) > 3)
                ok = false;
            for (Player p : room.players())
                if (room.lava.playingNow(p) && Math.abs(p.getX() - t[0]) + Math.abs(p.getY() - t[1]) < (near != null ? 3 : 7))
                    ok = false;
            if (ok)
                spots.add(t);
        }
        if (spots.isEmpty())
            return;
        int[] t = spots.get(random.nextInt(spots.size()));
        Npc a = new Npc(nextId++, "ALIEN", t[0], t[1]);
        a.hp = a.maxHp = ALIEN_HP;
        a.cooldown = now + 1500;
        a.nextMove = now + ALIEN_MS;
        npcs.add(a);
        sendAll(Packet.NPC, describe(a));
        if (near != null)
            room.message("The Overlord calls down an alien!");
        else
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
        zap(a, a.aim, " was zapped by an alien!");
        a.aiming = false;
        a.cooldown = now + Math.max(2200, 4200 - 60L * room.lava.round());
        a.nextMove = now + 500;
    }

    private void zap(Npc a, char d, String how) {
        List<int[]> line = beam(a.x, a.y, d);
        sendAll(Packet.FX, "ZAP " + a.x + " " + a.y + " " + d + " " + line.size());
        for (int[] t : line)
            for (Player p : room.players())
                if (room.lava.playingNow(p) && p.getX() == t[0] && p.getY() == t[1])
                    room.lava.kill(p, how, "LASER");
    }

    /* the tiles a laser (or a blaster shot) crosses, until it hits a rock. It flies over craters. */
    private List<int[]> beam(int x, int y, char d) {
        List<int[]> out = new ArrayList<>();
        int[] v = World.delta(d);
        for (int cx = x + v[0], cy = y + v[1]; room.world.walkable(cx, cy); cx += v[0], cy += v[1])
            out.add(new int[]{cx, cy});
        return out;
    }

    // ---- blasters

    /* a blaster with this many shots turns up on a free tile (or, dropped by the Overlord, near where it fell) */
    private void dropBlaster(Npc near, int shots) {
        List<int[]> spots = new ArrayList<>();
        for (int[] t : room.world.ground(room.world.spawnX(), room.world.spawnY())) {
            if (npcAt(t[0], t[1]) != null || room.world.solidAt(t[0], t[1], null) != null)
                continue;
            if (near != null && Math.abs(near.x - t[0]) + Math.abs(near.y - t[1]) > 2)
                continue;
            spots.add(t);
        }
        if (spots.isEmpty())
            return;
        int[] t = spots.get(random.nextInt(spots.size()));
        Npc b = new Npc(nextId++, "BLASTER", t[0], t[1]);
        b.shots = shots;
        npcs.add(b);
        sendAll(Packet.NPC, describe(b));
    }

    /** FIRE: shoot your blaster the way you last walked. The first alien (or the Overlord) in the way is hit. */
    public void fire(Player P) {
        long now = System.currentTimeMillis();
        if (!room.lava.playingNow(P) || P.ammo <= 0 || P.abductedBy != 0 || now - P.lastFire < FIRE_GAP_MS)
            return;
        P.lastFire = now;
        P.ammo--;
        Main.server.clientHandler.sendMessage(P.getServerID(), Packet.AMMO, "" + P.ammo);
        char d = P.lastDir == 0 ? 'S' : P.lastDir;
        List<int[]> line = beam(P.getX(), P.getY(), d);
        int length = Math.min(line.size(), SHOT_RANGE);
        Npc hit = null;
        for (int i = 0; i < length && hit == null; i++) {
            Npc n = npcAt(line.get(i)[0], line.get(i)[1]);
            if (n != null && (n.kind.equals("ALIEN") || n.kind.equals("BOSS"))) {
                hit = n;
                length = i + 1;
            }
        }
        sendAll(Packet.FX, "SHOT " + P.getX() + " " + P.getY() + " " + d + " " + length);
        if (hit == null)
            return;
        sendAll(Packet.FX, "HIT " + hit.x + " " + hit.y);
        if (hit.kind.equals("ALIEN")) {
            if (--hit.hp > 0) {
                sendAll(Packet.NPC, describe(hit));
                return;
            }
            gone(hit);
            nextLanding = now + 6000;   // the next one isn't far behind
            room.message(P.getName() + " blasted an alien!");
        } else if (--hit.hp <= 0) {
            gone(hit);
            room.message(P.getName() + " DEFEATED THE OVERLORD!");
            dropBlaster(hit, 12);
            dropBlaster(hit, 12);
        } else
            sendAll(Packet.NPC, describe(hit));
    }

    // ---- UFOs

    /* a UFO comes in from the edge of the map, after one of the players */
    private void ufoArrives(long now) {
        Player prey = randomPlayer();
        if (prey == null)
            return;
        int x, y;
        if (random.nextBoolean()) {
            x = random.nextBoolean() ? 0 : World.WIDTH - 1;
            y = random.nextInt(World.HEIGHT);
        } else {
            x = random.nextInt(World.WIDTH);
            y = random.nextBoolean() ? 0 : World.HEIGHT - 1;
        }
        Npc u = new Npc(nextId++, "UFO", x, y);
        u.expires = now + UFO_LIFE_MS;
        u.nextMove = now + UFO_MS;
        u.target = prey.getGameID();
        npcs.add(u);
        sendAll(Packet.NPC, describe(u));
        room.message("A UFO! Don't let it get over you.");
    }

    private void ufo(Npc u, long now) {
        Player victim = beaming(u);
        if (victim != null)
            return;   // hovering, beam on: the victim gets out or is taken (moon())
        if (now >= u.expires) {
            gone(u);
            return;
        }
        // anyone right under it (not already being taken) is caught
        for (Player p : room.players())
            if (room.lava.playingNow(p) && p.abductedBy == 0 && p.getX() == u.x && p.getY() == u.y) {
                p.abductedBy = u.id;
                p.abductEnds = now + ABDUCT_MS;
                p.mashes = 0;
                p.slideDir = 0;
                sendAll(Packet.FX, "BEAM " + p.getGameID() + " " + u.id + " " + ABDUCT_MS + " " + ESCAPE_PRESSES);
                room.message(p.getName() + " is being abducted! Mash SPACE (or ESCAPE) to break free!");
                return;
            }
        if (now < u.nextMove)
            return;
        u.nextMove = now + UFO_MS;
        Player prey = null;
        for (Player p : room.players())
            if (p.getGameID() == u.target && room.lava.playingNow(p) && p.abductedBy == 0)
                prey = p;
        if (prey == null) {
            prey = randomPlayer();
            if (prey != null)
                u.target = prey.getGameID();
        }
        char dir = 0;
        if (prey != null && random.nextInt(10) < 8) {
            int dx = prey.getX() - u.x, dy = prey.getY() - u.y;
            if (dx != 0 && (dy == 0 || random.nextBoolean()))
                dir = dx > 0 ? 'E' : 'W';
            else if (dy != 0)
                dir = dy > 0 ? 'S' : 'N';
        }
        if (dir == 0)
            dir = "NSEW".charAt(random.nextInt(4));
        int[] v = World.delta(dir);
        if (u.x + v[0] < 0 || u.y + v[1] < 0 || u.x + v[0] >= World.WIDTH || u.y + v[1] >= World.HEIGHT)
            return;
        step(u, dir);   // it flies: walls, rocks and craters don't stop it
    }

    /* the player this UFO is beaming up, or null */
    private Player beaming(Npc u) {
        for (Player p : room.players())
            if (p.abductedBy == u.id)
                return p;
        return null;
    }

    /** MASH: one press toward breaking out of a UFO's beam */
    public void mash(Player P) {
        long now = System.currentTimeMillis();
        if (P.abductedBy == 0 || !room.lava.playingNow(P) || now - P.lastMash < MASH_GAP_MS)
            return;
        P.lastMash = now;
        P.mashes++;
        if (P.mashes >= ESCAPE_PRESSES) {
            Npc u = byId(P.abductedBy);
            P.abductedBy = 0;
            sendAll(Packet.FX, "FREE " + P.getGameID());
            room.message(P.getName() + " broke free of the UFO!");
            if (u != null)
                gone(u);   // it gives up and flies off
        } else
            sendAll(Packet.FX, "MASH " + P.getGameID() + " " + P.mashes);
    }

    /** a UFO's beam lifts its victim off the ground: the lava below can't reach them */
    public boolean lifted(Player P) {
        return P.abductedBy != 0;
    }

    /** a player died: a UFO beaming them up takes them away, and their blaster is gone */
    public void died(Player P) {
        if (P.abductedBy != 0) {
            Npc u = byId(P.abductedBy);
            P.abductedBy = 0;
            sendAll(Packet.FX, "FREE " + P.getGameID());
            if (u != null)
                gone(u);
        }
        if (P.ammo != 0) {
            P.ammo = 0;
            Main.server.clientHandler.sendMessage(P.getServerID(), Packet.AMMO, "0");
        }
    }

    // ---- the Overlord: rounds 10, 20, 30...

    private void bossArrives(long now, int round) {
        List<int[]> spots = new ArrayList<>();
        for (int[] t : room.world.ground(room.world.spawnX(), room.world.spawnY())) {
            boolean ok = npcAt(t[0], t[1]) == null;
            for (Player p : room.players())
                if (room.lava.playingNow(p) && Math.abs(p.getX() - t[0]) + Math.abs(p.getY() - t[1]) < 8)
                    ok = false;
            if (ok)
                spots.add(t);
        }
        if (spots.isEmpty())
            spots = room.world.ground(room.world.spawnX(), room.world.spawnY());
        int[] t = spots.get(random.nextInt(spots.size()));
        Npc b = new Npc(nextId++, "BOSS", t[0], t[1]);
        b.hp = b.maxHp = 12 + 4 * (round / 10 - 1);
        b.nextMove = now + 1500;
        b.cooldown = now + 3000;      // its cross laser
        b.slamNext = now + 7000;      // its ground slam
        b.summonNext = now + 10000;   // calling down aliens
        npcs.add(b);
        sendAll(Packet.NPC, describe(b));
        room.message("Round " + round + ": THE OVERLORD HAS LANDED! " + b.hp + " hits to bring it down. Blasters ready!");
        dropBlaster(null, 10);
    }

    private void boss(Npc b, long now) {
        if (b.slamAt != 0) {                          // a slam is coming down
            if (now >= b.slamAt) {
                b.slamAt = 0;
                sendAll(Packet.FX, "BOOM " + b.x + " " + b.y + " " + SLAM_RADIUS);
                for (Player p : room.players())
                    if (room.lava.playingNow(p) && Math.abs(p.getX() - b.x) + Math.abs(p.getY() - b.y) <= SLAM_RADIUS)
                        room.lava.kill(p, " was flattened by the Overlord!", "SLAM");
                b.nextMove = now + 600;
            }
        } else if (b.aiming) {                        // the cross laser
            if (now >= b.fireAt) {
                for (char d : "NSEW".toCharArray())
                    zap(b, d, " was blasted by the Overlord!");
                b.aiming = false;
                b.cooldown = now + 3800 + random.nextInt(1500);
                b.nextMove = now + 500;
            }
        } else if (now >= b.slamNext && nearest(b.x, b.y, 4) != null) {
            b.slamNext = now + 8000 + random.nextInt(3000);
            b.slamAt = now + SLAM_MS;
            sendAll(Packet.FX, "SLAM " + b.x + " " + b.y + " " + SLAM_RADIUS + " " + SLAM_MS);
        } else if (now >= b.cooldown) {
            b.aiming = true;
            b.fireAt = now + BOSS_AIM_MS;
            for (char d : "NSEW".toCharArray())
                sendAll(Packet.FX, "AIM " + b.x + " " + b.y + " " + d + " " + beam(b.x, b.y, d).size() + " " + BOSS_AIM_MS);
        } else if (now >= b.summonNext) {
            b.summonNext = now + 12000;
            if (count("ALIEN") < MAX_ALIENS)
                land(now, b);
        } else if (now >= b.nextMove) {
            b.nextMove = now + BOSS_MS;
            Player prey = nearest(b.x, b.y, 99);
            char dir = prey != null ? toward(b, prey, true) : 0;
            if (dir == 0)
                dir = wander(b, true);
            step(b, dir);
        }
        slice(b, " was torn apart by the Overlord!", "BOSS");
    }

    // ---- shared

    private void gone(Npc n) {
        npcs.remove(n);
        sendAll(Packet.NPC, n.id + " GONE");
        if (n.kind.equals("UFO"))
            for (Player p : room.players())
                if (p.abductedBy == n.id) {
                    p.abductedBy = 0;
                    sendAll(Packet.FX, "FREE " + p.getGameID());
                }
    }

    private Npc byId(int id) {
        for (Npc n : npcs)
            if (n.id == id)
                return n;
        return null;
    }

    private Player randomPlayer() {
        List<Player> alive = new ArrayList<>();
        for (Player p : room.players())
            if (room.lava.playingNow(p) && p.abductedBy == 0)
                alive.add(p);
        return alive.isEmpty() ? null : alive.get(random.nextInt(alive.size()));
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

    /* snakes stay on the sand (and swim in the water) and out of the lava; aliens go anywhere walkable */
    private boolean canGo(int x, int y, boolean alien) {
        if (npcAt(x, y) != null)
            return false;
        if (alien)
            return room.world.walkable(x, y) && !room.world.crater(x, y);
        return (room.world.safe(x, y) || room.world.water(x, y)) && !room.lava.hotAt(x, y);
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
        String d = n.id + " " + n.kind + " " + n.x + " " + n.y + " " + n.dir;
        if (n.kind.equals("BLASTER"))
            d += " " + n.shots;
        else if (n.kind.equals("BOSS") || n.kind.equals("ALIEN"))
            d += " " + n.hp + " " + n.maxHp;
        return d;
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
