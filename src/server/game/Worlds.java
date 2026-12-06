/*
    THE FLOOR IS LAVA: the eight worlds. Written by Kane Templeton, 2026.

    Every world is 25 x 14 tiles, one character per tile:

        .  ground (grass, snow, sand, ash, pavement, moon dust)   walkable
        =  path                                                   walkable
        < > ^ v  a lane of a city road, and the way it goes         walkable
        +  where city roads cross                                  walkable
        _  ice: you slide until you reach something that isn't    walkable
        L  a lava river: walk on it and you're dead                walkable
        #  rock, a building                                        blocked
        ~  water                    blocked (in the desert you can wade in and drink)
        T  a tree, a pine, a cactus                                blocked
        V  a volcano, which erupts                                 blocked
        o  a snake's burrow                                        blocked
        O  a crater                                                walk in and you fall in (in a game)
        *  Pac-Man: a power pellet (where one starts)              walkable
        ,  Pac-Man: floor with no dot (the tunnel)                 walkable
        H  Pac-Man: the ghost house, where you start               walkable, until you've left it
        -  Pac-Man: the ghost house's door                         walkable, until you've left
        (and in Pac-Man every . starts with a dot on it)

    Chaos has no fixed map: its walls are dealt again every round (World.java).

    The lava of the game can only fall on . = and _, and only where a player
    could get to from the spawn.
 */
package server.game;

public final class Worlds {

    public static final int MEADOW = 0, WINTER = 1, DESERT = 2, VOLCANO = 3, CITY = 4, MOON = 5, PACMAN = 6, CHAOS = 7;
    public static final int COUNT = 8;

    public static final String[] NAMES = {"Meadow", "Winter", "Desert", "Volcano", "City", "Moon", "Pac-Man", "Chaos"};

    /** the line in the chat when a world opens */
    public static final String[] BLURB = {
        "Grass, water, rock, and the floor.",
        "Ice is slippery: step on it and you slide until you reach snow.",
        "Snakes come out of the burrows, and one bite kills. The heat dries you out: wade into the water to drink, or die of thirst.",
        "The lava rivers are always hot. Keep away from a volcano that rumbles: its lava stays for 6 rounds.",
        "Cars don't stop for anybody, muggers come out of the buildings, and every round a whole block of sidewalk turns to lava.",
        "Hardly any gravity, so you move slowly. Don't fall in a crater. Grab blasters, dodge UFOs, and from round 3, aliens land: 5 shots to bring one down.",
        "You're a ghost. Get out of the ghost house before it turns to lava, and you can't go back in. Don't touch Pac-Man, and when he eats a power pellet, RUN.",
        "Nothing here stays the same. Good luck.",
    };

    /** how often a player may step, in ms. On the moon there is hardly any gravity. */
    public static final long[] STEP_MS = {110, 110, 110, 110, 110, 240, 110, 110};

    public static final int[][] SPAWN = {{12, 4}, {12, 6}, {12, 6}, {12, 5}, {11, 6}, {12, 6}, {12, 6}, {12, 6}};

    public static final String[][] MAPS = {
        { // 1 Meadow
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
        },
        { // 2 Winter
            "#########################",
            "#__...T.....____....T___#",
            "#__T.......______....___#",
            "#_....##...______...##..#",
            "#..........____.....##..#",
            "#.T..====.........T.....#",
            "#....=......=======.....#",
            "#__..=..______....=.__..#",
            "#.##.=..______....=____.#",
            "#....=...____.....=.__T.#",
            "#..T.=..________..=.___.#",
            "#____=========....=.##..#",
            "#.T.___...T...___.T..__.#",
            "#########################",
        },
        { // 3 Desert
            "#########################",
            "#....T......o.....T.....#",
            "#.o.....##.......~~~..o.#",
            "#.......##..T....~~~....#",
            "#..T..........o.........#",
            "#==========.......T..o..#",
            "#.........=..o..........#",
            "#..o..T...=.....##..T...#",
            "#.........=.....##......#",
            "#.~~..o...==========....#",
            "#.~~.............o...T..#",
            "#....T...o.....T.....o..#",
            "#..o.........o......T...#",
            "#########################",
        },
        { // 4 Volcano
            "#########################",
            "#.....LL........#.......#",
            "#..V..LL....V...#...V...#",
            "#......L..........V.LL..#",
            "#..##..L.....V##....LL..#",
            "#......=................#",
            "#..===.L......V.....V...#",
            "#..=...L............##..#",
            "#V.=...LL......LLL......#",
            "#..=..##L..V...LLL...V..#",
            "#..=....L.....LL........#",
            "#.V.....=....LL.....##..#",
            "#.....V......L...V......#",
            "#########################",
        },
        { // 5 City: two-lane roads, one way per lane, driving on the right
            "#########################",
            "#.....v^........v^......#",
            "#.##..v^.####...v^.###..#",
            "#.##..v^.####...v^.###..#",
            "#<<<<<++<<<<<<<<++<<<<<<#",
            "#>>>>>++>>>>>>>>++>>>>>>#",
            "#.....v^........v^......#",
            "#.##..v^.T..T...v^..##..#",
            "#.##..v^...~~...v^..##..#",
            "#<<<<<++<<<<<<<<++<<<<<<#",
            "#>>>>>++>>>>>>>>++>>>>>>#",
            "#.....v^........v^..###.#",
            "#.##..v^.####...v^......#",
            "#########################",
        },
        { // 6 Moon
            "#########################",
            "#.....O.......#.........#",
            "#..........O......OO....#",
            "#..##..............O..#.#",
            "#..#......OO............#",
            "#.........OO.....##.....#",
            "#....O..........O.......#",
            "#........#..............#",
            "#..OO....#.....O....OO..#",
            "#..OO...............OO..#",
            "#.........#...O.........#",
            "#.##.....##.........#...#",
            "#......O...........O....#",
            "#########################",
        },
        { // 7 Pac-Man: no dead ends; the tunnel on row 6 wraps round to the other side
            "#########################",
            "#*.....#.........#.....*#",
            "#.##.#.#.###.###.#.#.##.#",
            "#.......................#",
            "#.##.#.#.###-###.#.#.##.#",
            "#....#.#.#HHHHH#.#.#....#",
            ",,,,.....#HHHHH#.....,,,,",
            "#.##.#.#.#HHHHH#.#.#.##.#",
            "#.##.#.#.#######.#.#.##.#",
            "#.......................#",
            "#.##.###.###.###.###.##.#",
            "#*.#.................#.*#",
            "#....#.............#....#",
            "#########################",
        },
        { // 8 Chaos: just the edge. The walls inside are dealt again every round.
            "#########################",
            "#.......................#",
            "#.......................#",
            "#.......................#",
            "#.......................#",
            "#.......................#",
            "#.......................#",
            "#.......................#",
            "#.......................#",
            "#.......................#",
            "#.......................#",
            "#.......................#",
            "#.......................#",
            "#########################",
        },
    };

    private Worlds() {}
}
