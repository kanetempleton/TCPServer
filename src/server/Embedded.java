/*
    Runs the server inside another Java program instead of from the command
    line. Written in 2026 so the JBend live demo can launch this server as one
    of its threads; nothing here depends on JBend.

    Settings come from system properties:
        -Dgame2018.port=10018      (default 10000)
        -Dgame2018.bind=127.0.0.1  (default 127.0.0.1: reachable from this machine only)
        -Dgame2018.data=some/dir   (default data)
 */
package server;

public class Embedded implements Runnable {

    public void run() {
        int port = Integer.getInteger("game2018.port", NIOServer.DEFAULT_PORT);
        String bind = System.getProperty("game2018.bind", "127.0.0.1");
        String data = System.getProperty("game2018.data", "data");
        Main.start(port, bind, data, false);
    }
}
