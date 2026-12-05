/*
    THE FLOOR IS LAVA: the six worlds. Written by Kane Templeton, 2026.

    Every world is 25 x 14 tiles, one character per tile:

        .  ground (grass, snow, sand, ash, pavement, moon dust)   walkable
        =  path                                                   walkable
        < > ^ v  a lane of a city road, and the way it goes         walkable
        +  where city roads cross                                  walkable
        _  ice: you slide until you reach something that isn't    walkable
        L  a lava river: walk on it and you're dead                walkable
        #  rock, a building                                        blocked
        ~  water                                                   blocked
        T  a tree, a pine, a cactus                                blocked
        V  a volcano, which erupts                                 blocked
        o  a snake's burrow                                        blocked
        O  a crater                                                walk in and you fall in (in a game)

    The lava of the game can only fall on . = and _, and only where a player
    could get to from the spawn.
 */
package server.game;

public final class Worlds {

    public static final int MEADOW = 0, WINTER = 1, DESERT = 2, VOLCANO = 3, CITY = 4, MOON = 5;
    public static final int COUNT = 6;

    public static final String[] NAMES = {"Meadow", "Winter", "Desert", "Volcano", "City", "Moon"};

    /** the line in the chat when a world opens */
    public static final String[] BLURB = {
        "Grass, water, rock, and the floor.",
        "Ice is slippery: step on it and you slide until you reach snow.",
        "Snakes come out of the burrows, and one bite kills.",
        "The lava rivers are always hot. Keep away from a volcano that rumbles.",
        "Cars don't stop for anybody. Stand in the road and you get shoved.",
        "Hardly any gravity, so you move slowly. Don't fall in a crater. Grab blasters, dodge UFOs, and from round 5, aliens land.",
    };

    /** how often a player may step, in ms. On the moon there is hardly any gravity. */
    public static final long[] STEP_MS = {110, 110, 110, 110, 110, 240};

    public static final int[][] SPAWN = {{12, 4}, {12, 6}, {12, 6}, {12, 5}, {11, 6}, {12, 6}};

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
            "#.....T.....____....T...#",
            "#..T.......______.......#",
            "#.....##...______...##..#",
            "#..........____.....##..#",
            "#.T..====.........T.....#",
            "#....=......=======.....#",
            "#....=..______....=.__..#",
            "#.##.=..______....=____.#",
            "#....=...____.....=.__T.#",
            "#..T.=............=.....#",
            "#....=========....=.##..#",
            "#.T.......T.......T.....#",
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
            "#......L............LL..#",
            "#..##..L......##....LL..#",
            "#......=................#",
            "#..===.L......V.....V...#",
            "#..=...L............##..#",
            "#V.=...LL......LLL......#",
            "#..=..##L......LLL...V..#",
            "#..=....L.....LL........#",
            "#.V.....=....LL.....##..#",
            "#............L..........#",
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
    };

    private Worlds() {}
}
