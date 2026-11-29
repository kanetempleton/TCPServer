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

- A game starts a few seconds after someone is online. Anyone who logs in while a game is running watches it as a
  ghost and plays in the next one.
- Each round: a short pause, then some tiles bubble for a few seconds, go still and look normal again, and then
  turn to lava. Anyone on a lava tile dies, and so does anyone who walks onto one while it is hot.
- Round 1 melts 8 tiles and each round melts 4 more, up to 70% of the floor. Tiles within two steps of a living
  player are four times as likely to be picked. The warnings get shorter each round.
- The game ends when everyone is dead. Alone: "You survived X rounds!" and the world record, with a
  congratulations banner if you broke it. With others: "NAME WINS! Survived X rounds" (players who die in the
  same final round share it), and the record for the most rounds survived, by whom, against how many players, and
  when. Logging out mid-game counts as dying.
- Records are kept in `<data dir>/lava_records.txt`.

The rules are the same alone or with others, and the same on every client.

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
| `WELCOME` / `REJECT` | server | Login accepted / refused, with the reason |
| `TEXT` | both | A line of text. The server announces logins and logouts this way. |
| `POLL` | both | The server asks `<poll id> ALIVE` once a minute; a client that does not answer `<poll id> HELLO` within ten seconds is disconnected. |
| `DCONNECT` | both | The client asks to leave; the server answers `OK` and closes. |

Added in 2026 for the world (`src/server/game/World.java`):

| Type | Direction | Data after the id |
|---|---|---|
| `YOU` | server | Your player id |
| `MAP` | server | `<width> <height> <tiles>`, one character per tile, row by row: `#` rock, `~` water, `.` grass, `=` path |
| `PLAYER` | server | `<player id> <name> <x> <y>`: a player appeared or moved |
| `LEAVE` | server | `<player id>`: a player left |
| `MOVE` | client | `N`, `S`, `E` or `W`: one step. The server checks the tile and allows a step every 110 ms. |
| `CHAT` | both | From a client, the text; from the server, `<name> <text>`. Up to 80 characters; `[`, `]` and `%` are removed so nobody can type a packet boundary. |

Positions are saved in the account file (line 2, `x y`) when a player leaves.

Added in 2026 for The Floor Is Lava (`src/server/game/Lava.java`), all from the server:

| Type | Data after the id |
|---|---|
| `PHASE` | `<phase> <round> <ms left> <alive> <playing>`. Phases: `IDLE` (nobody online), `LOBBY` (next game counting down), `READY`, `BUBBLE`, `CALM` (the bubbling stopped), `LAVA`, `OVER` |
| `TILES` | `BUBBLE`, `LAVA` or `NONE`, then the tiles as `x,y;x,y;...` |
| `ALIVE` | `<player id> 1` or `<player id> 0`: in the game, or dead or spectating |
| `OVER` | `<headline>\|<record line>\|<1 if you just set the world record, else 0>` |

## Run it

Needs a JDK (11+).

```sh
./build.sh
./run.sh                 # port 10000, the port the desktop client expects
./run.sh 10018 127.0.0.1 # another port, reachable from this machine only
```

Accounts are files in `data/users/`, one per user, holding a salted PBKDF2 hash of the password.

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
  game/Lava.java       The Floor Is Lava: rounds, tiles, deaths, spectators, records (2026)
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
