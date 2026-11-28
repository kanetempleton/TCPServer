/*
    Main class
    creates and runs two threads: one for the server, one for the game
    Written by Kane Templeton Jan 22, 2019
    2026: port, bind address and data directory are configurable.
 */
package server;

import server.game.Game;

public class Main {

    public static NIOServer server;
    public static Game game;

    /**
     * Usage: java server.Main [port] [bind-address] [data-directory]
     * Defaults: port 10000 (what the desktop client connects to), every
     * interface, and ./data for account files.
     */
    public static void main(String[] args) {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : NIOServer.DEFAULT_PORT;
        String bind = args.length > 1 ? args[1] : null;
        String data = args.length > 2 ? args[2] : "data";
        start(port, bind, data, true);
    }

    /** Start the server and game threads. With console false nothing is read from standard input. */
    public static void start(int port, String bind, String dataDir, boolean console) {
        game = new Game();
        server = new NIOServer(port, bind, dataDir, console);
        Thread s = new Thread(server, "game2018-server");
        Thread g = new Thread(game, "game2018-game");
        s.setDaemon(!console);
        g.setDaemon(true);
        g.start();
        s.start();
    }
}
