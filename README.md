# TCPServer: The Floor Is Lava

The server for **The Floor Is Lava**, a multiplayer survival game: tiles bubble, go quiet, then turn to lava under
anyone still standing on them, and the last player alive wins.

It started as the server half of the first multiplayer game I tried to write, in December 2018: a Java NIO server with a packet
format I made up, a login system, and a console. The client half is [kanetempleton/client](https://github.com/kanetempleton/client).

**Play it:** https://kanetempleton.com/play/java-game (the page shows every packet as it crosses the wire)

In 2019 the game never got past the login screen: the client logged in and arrived at a screen that said "render
gameplay here". The networking underneath was real, though, and everything I built later
([JBend](https://github.com/kanetempleton/JBend), the C game server, the MMO server) started as an attempt to do
this part properly.

The 2026 release finally adds the world the 2019 version was building toward: one shared map, players walking on
it, and chat, in the same packet format. Then it became a game. Both the original Swing client and the browser port
support it, and they play together.

## The game

- After logging in you choose **Single player** or **Multiplayer**. Single player is a game of your own: you pick
  the world, and nobody else is in it. Multiplayer puts you in the one shared lobby.
- In the lobby everyone votes for a world (click one, or press 1 to 8) and clicks **Ready**, and the game starts
  (after a 3-second countdown) once there are at least two players and all of them are ready. Click **Spectate** instead to just watch: spectators don't need to be
  ready. Anyone who comes into the lobby while a game is on watches it as a ghost and can play the next one.
- **Menu** (or Esc) goes back to the menu from anywhere. Leaving in the middle of a game counts as dying.
- Each round: a short pause, then some tiles bubble for a few seconds, go still and look normal again, and then
  turn to lava. Anyone on a lava tile dies, and so does anyone who walks onto one while it is hot.
- Round 1 melts 8 tiles and each round melts 4 more, up to 70% of the floor. Tiles within two steps of a living
  player are four times as likely to be picked. The warnings get shorter each round.
- The game ends when everyone is dead. Alone: "You survived X rounds!" and the world record, with a
  congratulations banner if you broke it. With others: "NAME WINS! Survived X rounds" (players who die in the
  same final round share it), and the record for the most rounds survived, by whom, against how many players, and
  when. Logging out mid-game counts as dying.
- Players are solid: you can't walk onto a tile someone else is standing on. The dead and the spectators are
  ghosts and walk through everyone.
- In a multiplayer game, pushing is on from the first round: walk into a player and you shove them one tile, into
  the lava if that's where it goes. If they walk back into you at the same time, the pushes cancel out.
- Records are kept per world in `<data dir>/lava_records.txt`, one line per world: the single player record, and
  the multiplayer record, each with who holds it. The world picker and the voting cards show every world's
  record and its holder (`RECORDS`), and the end of a game names the holder too.

The rules are the same on every client.

### Eight worlds

In single player you pick the world before each game. In multiplayer the lobby votes on it: the world with the most
votes wins, a tie is settled at random among the tied worlds, and if nobody votes it's any world. You can vote (and
change your vote) any time before the game starts, ready or not; spectators don't vote.

| | World | What else is out to get you |
|---|---|---|
| 1 | Meadow | Nothing. The original map. |
| 2 | Winter | Ice instead of water, lots of it. Step onto it and you slide, and can't steer, until you reach snow or hit something. |
| 3 | Desert | Snake burrows. One rattles, then a snake comes out and hunts the nearest player for a few seconds. Touch it, or let it reach you, and it bites. Snakes swim. More snakes as the rounds go up. The heat dries you out: a full canteen lasts 45 seconds in round 1, a second and a half less each round, down to 15 from round 21. Wade into the water (in the desert you can) and stand in it to drink: empty to full in two and a half seconds. At 0 you die of thirst. The game's lava never lands on water. |
| 4 | Volcano | Rivers of lava that are always hot: you can walk into them, once. Volcanoes rumble, glow and smoke for a moment, with the tiles their lava will land on marked, then erupt, dropping lava on those tiles (up to two steps away). That lava stays for 6 rounds, then hardens into stone nobody can walk on for 3 more rounds, then crumbles. Thirteen volcanoes, one right beside the spawn. |
| 5 | City | Two-lane roads, one way per lane, driving on the right, with cars on them all the time. Cars keep to their lanes, turn at crossings and swing into the other lane at the end of a road, so they never meet head on. A car shoves anyone in its way one tile along its lane; if that tile is a wall, you're crushed. The push that pins you against a wall gives you one car step to get away. More cars as the rounds go up. Every round's lava also fills one whole block of sidewalk (the pavement between roads, buildings and the edge), a different block each time, so nobody can sit out the game on one patch away from the cars. From round 2, **muggers** step out of the buildings and walk the sidewalks after the nearest player, at a third of your speed; one that catches you stabs you. They go back inside after a while, and the lava gets any that walk into it. |
| 6 | Moon | Hardly any gravity: you take a step every 240 ms instead of every 110. Craters are pits: walk (or get shoved) into one and you fall in; lava never lands on them, and outside a game you can't walk into them. From round 3 an alien lands, and another every three rounds. Aliens walk toward you and slice you if you step right next to one (sharing a side; corners don't count). Line up with one and it takes aim (a dashed red line) and, half a second later, fires a laser down that row or column, which stops at the first rock. From round 3, **blasters** turn up with 5 to 12 shots: walk over one to pick it up (its shots add to yours), and `FIRE` shoots the way you last walked, hitting the first alien in the way. An alien takes 5 shots, and shows a health bar once it's hit. From round 3, **UFOs** fly in at random, over anything. One that gets over you beams you up: you can't move or be shoved, the lava below can't reach you, and you have 10 seconds to send `MASH` 50 times or you're taken. Shots pass under UFOs. On rounds 10, 20, 30... **the Overlord** lands: a boss with 20 health (10 more for every other player in a multiplayer game, and 4 more each time it comes back), a four-way laser, a slam that kills everyone within 2 tiles after a warning, and aliens it calls down. On a round that's both (30, 60...), both come. It drops two full blasters when it falls. |
| 7 | Pac-Man | A Pac-Man maze, and you're one of the ghosts. Everyone starts in the ghost house, which turns to lava every round, and once you've left it (door and all) you can't go back in. The tunnel on the middle row wraps round to the other side. Pac-Man goes round eating the dots, the shortest way to the nearest one; touch him and you die. Eat a power pellet (one in each corner) and the ghosts turn blue and flash, and for 6 seconds (a second less each level, never under 1.5) he hunts the nearest ghost he can reach. When he's eaten every dot the maze fills up again, everyone goes back in the house, the round starts over, and he's faster: the next level. |
| 8 | Chaos | The hardest world. The walls are dealt again every round (nobody is ever walled in). Two pairs of portals open each round: step on one and you come out of the other. From round 2, entities drift through the walls after the nearest player, more and faster as the rounds go up; touch one and you're gone. From round 3 reality flips, again and again: everyone's controls are reversed for 12 seconds at a time, with only 3 to 6 seconds the right way round in between. And every few seconds (more often as the rounds go up) something else happens, more kinds of it as the game goes on: from round 2 a **wave of reality** shoves everyone two tiles the same way, or **lava rains** down on a handful of tiles a second after their shadows appear (it stays for the round); from round 3 the world is **mirrored** for 8 seconds; from round 4 **time drags** for one player (every step takes twice as long for 6 seconds); from round 5 **reality shuffles** everybody into each other's places (alone, you're thrown somewhere else). From round 4, up to three **doppelgangers** walk about looking just like players, names and all; touch one and you die. There's half as much lava again, with 30% less warning. |

The maps are in `src/server/game/Worlds.java`, the creatures and volcanoes in `src/server/game/Hazards.java`.

### Guests

The Guest button logs in without an account. The server picks a name like `Guest4821`. Nothing is saved, and if a
guest sets a record it goes under that name, not one they chose. New account names starting with `Guest` are
refused, so a guest name can't be taken.

## The protocol

Every message is a text packet:

```
[%[ <data length, 4 digits> <type length> <TYPE> <data> ]%]
```

`<data>` always begins with a number and a space. From a client it is the id the server assigned to it; from the
server it is the id of the client being addressed.

```
server -> client   [%[ 0010 7 CONNECT 0 ACCEPT 0 ]%]            you are client 0
client -> server   [%[ 0015 5 LOGIN 0 kane;;hunter2 ]%]         username;;password
server -> client   [%[ 0022 7 WELCOME 0 New account created. ]%]
server -> client   [%[ 0031 4 TEXT 0 kane has logged in. 1 online. ]%]
server -> client   [%[ 0009 4 POLL 0 4 ALIVE ]%]                poll number 4: are you there?
client -> server   [%[ 0009 4 POLL 0 4 HELLO ]%]
client -> server   [%[ 0003 8 DCONNECT 0 0 ]%]
server -> client   [%[ 0004 8 DCONNECT 0 OK ]%]
```

| Type | Direction | Meaning |
|---|---|---|
| `CONNECT` | server | Sent on connecting: `ACCEPT <your id>` |
| `LOGIN` | client | `username;;password`. A username nobody has used becomes a new account. |
| `GUEST` | client | No data: log in as a guest (2026). |
| `WELCOME` / `REJECT` | server | Login accepted / refused, with the reason |
| `TEXT` | both | A line of text. The server announces logins and logouts this way. |
| `POLL` | both | The server asks `<poll id> ALIVE` once a minute; a client that does not answer `<poll id> HELLO` within ten seconds is disconnected. |
| `DCONNECT` | both | The client asks to leave; the server answers `OK` and closes. |

Added in 2026 for the world (`src/server/game/World.java`):

| Type | Direction | Data after the id |
|---|---|---|
| `YOU` | server | Your player id |
| `WORLD` | server | `<1-8> <name> <step ms>`: which world everyone is in, sent before its `MAP`, and how often you may step in it |
| `MAP` | server | `<width> <height> <tiles>`, one character per tile, row by row (sent again whenever Chaos deals new walls): `.` ground (a dot on it, in Pac-Man), `*` a power pellet, `,` floor with no dot, `H` the ghost house, `-` its door, `=` path, `<` `>` `^` `v` a lane of a city road and the way it goes, `+` a crossing, `_` ice, `L` lava river (walkable, deadly), and blocked: `#` rock or building, `~` water (in the desert you can wade in), `T` tree or cactus, `V` volcano, `o` snake burrow, `O` crater |
| `PLAYER` | server | `<player id> <name> <x> <y>`: a player appeared or moved |
| `LEAVE` | server | `<player id>`: a player left |
| `MOVE` | client | `N`, `S`, `E` or `W`: one step. The server checks the tile and the other players, and allows a step every 110 ms (240 on the moon). |
| `CHAT` | both | From a client, the text; from the server, `<name> <text>`. Up to 80 characters; `[`, `]` and `%` are removed so nobody can type a packet boundary. |

Positions are saved in the account file (line 2, `world x y`) when a player leaves, and used again if the
player comes back to the same world.

Added in 2026 for The Floor Is Lava (`src/server/game/Lava.java` and `Hazards.java`):

| Type | Direction | Data after the id |
|---|---|---|
| `PHASE` | server | `<phase> <round> <ms left> <alive> <playing>`. Phases: `IDLE` (nobody here), `PICK` (waiting for the single player to pick a world), `WAIT` (the multiplayer lobby, waiting for everyone to be ready), `LOBBY` (the game counting down), `READY`, `BUBBLE`, `CALM` (the bubbling stopped), `LAVA`, `OVER` |
| `PICK` | client | `<1-8>`: the single player picks a world. In the multiplayer lobby it's your vote for the next world, and `0` takes it back. |
| `MODE` | client | `SOLO`, `MULTI` or `MENU`: play alone, join the multiplayer lobby, or go back to the menu |
| `MODE` | server | `MENU <players in the lobby> <1 if a multiplayer game is on>` when you're at the menu; `SOLO` or `MULTI` when you've joined a game (its `WORLD`, `MAP` and players follow) |
| `READY` | client | `1` or `0`: in the lobby, ready to play or not yet |
| `SPECTATE` | client | `1` or `0`: in the lobby, just watch or play after all |
| `ROSTER` | server | The lobby: `<player id>:<R\|N\|S>;...` for ready, not ready and spectating, or `NONE` |
| `VOTES` | server | Sent with the roster: `<player id>:<world 1-8>;...` for who voted for which world, or `NONE` |
| `TILES` | server | `BUBBLE`, `LAVA` or `NONE`, then the tiles as `x,y;x,y;...` |
| `ALIVE` | server | `<player id> 1` or `<player id> 0 [cause]`: in the game, or dead or spectating. The cause of a death: `LAVA`, `RIVER`, `ERUPTION`, `SNAKE`, `ALIEN`, `LASER`, `CAR`, `CRATER`, `UFO`, `BOSS` (the Overlord's touch), `SLAM` (its ground slam), `THIRST`, `MUGGER`, `PACMAN`, `ENTITY`, `DOPPEL` or `LEFT` |
| `OVER` | server | `<headline>\|<record line>\|<1 if you just set the world record, else 0>` |
| `NPC` | server | `<npc id> CAR\|SNAKE\|UFO\|MUGGER <x> <y> <N\|S\|E\|W>`: one appeared or moved; `<npc id> ALIEN <x> <y> <dir> <health> <most health>`: an alien; `<npc id> PACMAN <x> <y> <dir> <1 if hunting>`; `<npc id> ENTITY <x> <y> <dir>`; `<npc id> PORTAL <x> <y> <dir> <pair>`; `<npc id> DOPPEL <x> <y> <dir> <name>`; `<npc id> BLASTER <x> <y> <dir> <shots>`: a blaster on the ground; `<npc id> BOSS <x> <y> <dir> <health> <most health>`: the Overlord; `<npc id> GONE`: it left |
| `FX` | server | `RUMBLE <x> <y> <ms> <tiles>`: a volcano erupts in ms, and its lava lands on these tiles. `RATTLE <x> <y> <ms>`: a snake comes out of this burrow in ms. `AIM <x> <y> <dir> <length> <ms>`: an alien fires this way in ms. `ZAP <x> <y> <dir> <length>`: it fires. `SHOT <x> <y> <dir> <length>`: a player's blaster shot, and `HIT <x> <y>` what it hit. `BEAM <player id> <ufo id> <ms> <presses>`: a UFO is beaming this player up, `MASH <player id> <presses so far>`, and `FREE <player id>` when the beam lets go. `SLAM <x> <y> <radius> <ms>`: the Overlord's slam lands in ms, and `BOOM <x> <y> <radius>` when it does. `EAT <x> <y>`: Pac-Man ate the dot there. `SCARED <ms>`: the ghosts are blue for ms (0: not any more). `INVERT <ms>`: Chaos reversed everyone's controls for ms. `WAVE <dir>`: a wave shoves everyone that way. `DRIP <x> <y> <ms>`: lava rains onto that tile in ms. `MIRROR <ms>`: draw the world mirrored. `SLOW <player id> <ms>`: time drags for that player |
| `AMMO` | server | `<shots>`: how many shots your blaster has left (to you only) |
| `FIRE` | client | fire your blaster |
| `MASH` | client | one press toward breaking out of a UFO's beam (presses closer than 35 ms apart don't count) |
| `DOTS` | server | `<dots> <pellets>`: every Pac-Man dot and power pellet left, each `x,y;x,y;...` or `NONE` |
| `WATER` | server | `<0-100>`: how much water you have left, in the desert (to you only) |
| `RECORDS` | server | `<world>,<solo rounds>,<holder>,<multiplayer rounds>,<holders>;...` for all eight worlds (holders joined with `/`, `-` for nobody yet): when a world is to be picked or voted on, and when you log in |
| `HOT` | server | `<lava> <stone>`: where eruptions' lava is, and where it has hardened into stone; each `x,y;x,y;...` or `NONE` |

## Run it

Needs a JDK (11+).

```sh
./build.sh
./run.sh                 # port 10000, the port the desktop client expects
./run.sh 10018 127.0.0.1 # another port, reachable from this machine only
```

Accounts are files in `data/users/`, one per user, holding a salted PBKDF2 hash of the password.

Settings for testing, passed to Java as `-D` options:
- `-Dlava.firstRound=20` starts every game at round 20 (to meet the Overlord without surviving 19 rounds first)
- `-Ddesert.thirstSecs=8` makes a full canteen last 8 seconds, to test dying of thirst
- `-Dpacman.ms=60` makes Pac-Man step every 60 ms, `-Dpacman.scaredMs=1000` keeps the ghosts blue that long, and
  `-Dpacman.dots=3` leaves only the dots within 3 steps of his start, to watch him clear the maze
- `-Dchaos.events=RAIN,SHUFFLE` makes Chaos pick only from those events (`WAVE`, `RAIN`, `MIRROR`, `SLOW`, `SHUFFLE`)
- `-Dlava.maxTiles=4` caps the lava at 4 tiles a round, so you can stay alive long enough to watch a hazard
- `-Dmoon.ufoEvery=3000` sends a UFO every 3 seconds (from round 3), every time

Console commands, typed into the server's terminal:

| Command | Does |
|---|---|
| `info`, `connections` | Number of connected clients |
| `talk <id> <text>` | Send a TEXT packet to a client |
| `kick <id>` | Disconnect a client |
| `poll <message> <milliseconds>` | Start a poll by hand |
| `file make\|append <name> <text>` | Write a file |
| `stop` | Shut down |

## Layout

```
src/server/
  Main.java            starts the server and game threads
  NIOServer.java       the selector loop: accept, read, tick
  ClientHandler.java   connected clients, ids, sending, polls
  Packet.java          the packet format: build, parse, split a stream into packets
  PacketHandler.java   what each packet type does
  Embedded.java        runs the server inside another Java program (used by the JBend demo)
  game/World.java      the map, movement, chat, saved positions (2026)
  game/Lava.java       The Floor Is Lava: rounds, tiles, deaths, spectators, picking a world, records (2026)
  game/Worlds.java     the six maps (2026)
  game/Room.java       one game: its world, its players, its clock (2026)
  game/Rooms.java      the menu, a room for every single player, the one multiplayer room (2026)
  game/Hazards.java    cars, muggers, snakes, thirst, volcanoes, aliens, blasters, UFOs, the Overlord, Pac-Man, and Chaos (2026)
  game/login/          LoginHandler, User
  game/entity/         Entity, Player, the managers (the beginnings of a game)
  command/             the console commands
  util/                Poll, FileHandler, Misc
```

## What changed in 2026

This release makes it safe to put on a public server. The design is the same: one thread, one selector, the same
classes, the same packets on the wire, and the 2018 desktop client still connects to it.

- **Reads.** The server had one 256-byte buffer for all clients and treated each read as a set of whole packets,
  so a packet split across two reads was lost and a longer one was cut off. Each client now has its own buffer,
  and incomplete packets wait for the rest.
- **Identity.** A packet's sender was whatever id the packet claimed, so any client could log in, answer polls or
  disconnect as any other. A packet is now only accepted from the socket its id belongs to.
- **Accounts.** Passwords were stored and logged in plain text, and the username went straight into a file path
  (`../../anything` worked). Passwords are hashed, an old plain-text file is converted when its owner next logs in,
  and usernames are limited to letters, digits and underscores.
- **Malformed input.** Anything that did not parse threw an exception in the main loop. Bad packets are now
  ignored and logged, and oversized ones drop the connection.
- **Ids.** Client ids were never reused, so the server's 1001st connection, ever, ran off the end of the client
  table and killed the server thread.
- **CPU.** The server loop woke up a thousand times a second and the game thread was `while (true) {}`. Both now
  sleep when there is nothing to do.
- **Configuration.** Port, bind address and data directory are arguments instead of constants.
- Logins and logouts are announced to logged-in players.
- **The world:** a shared map with walking, chat and saved positions. See the protocol tables above.
- **The game:** The Floor Is Lava. It runs on the selector thread, ticked between selects (which now wait at most
  50 ms), so it shares no state with another thread.
