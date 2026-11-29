/*
    The main server file.
    Handles incoming connections
    and server loop stuff

    2026: rewritten around the same design (one thread, one selector) to fix
    what made the 2018 version fall over: a 256-byte read buffer shared by all
    clients, packets split across reads, ids taken on trust from the packet,
    and a loop that never slept.
*/
package server;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;

import server.command.CommandHandler;

public class NIOServer implements Runnable {

    public static final int DEFAULT_PORT = 10000;

    public final int PORT;
    private final String bindAddress;
    private final boolean console;
    public final String dataDirectory;

    public ClientHandler clientHandler;
    public CommandHandler commandHandler;
    public PacketHandler packetHandler;

    private ServerSocketChannel socketChannel;
    private Selector selector;
    private final ByteBuffer buffer = ByteBuffer.allocate(2048);
    private long lastTime;
    public int t_sec, t_min, t_hr;
    private volatile boolean killServer;

    public NIOServer() {
        this(DEFAULT_PORT, null, "data", true);
    }

    public NIOServer(int port, String bind, String dataDir, boolean console) {
        PORT = port;
        bindAddress = bind;
        dataDirectory = dataDir;
        this.console = console;
        clientHandler = new ClientHandler();
        commandHandler = new CommandHandler();
        packetHandler = new PacketHandler();
        lastTime = System.currentTimeMillis();
    }

    /* run():
        called when this thread is started
    */
    public void run() {
        try {
            new File(dataDirectory, "users").mkdirs();
            socketChannel = ServerSocketChannel.open();
            socketChannel.socket().setReuseAddress(true);
            socketChannel.socket().bind(bindAddress == null ? new InetSocketAddress(PORT) : new InetSocketAddress(bindAddress, PORT));
            socketChannel.configureBlocking(false);
            selector = Selector.open();
            socketChannel.register(selector, SelectionKey.OP_ACCEPT);
            print("Starting server on " + (bindAddress == null ? "*" : bindAddress) + ":" + PORT + "...");

            if (console)
                startConsole();

            while (!killServer) {
                selector.select(50);   // often enough for the lava's timing
                Iterator<SelectionKey> it = selector.selectedKeys().iterator();
                while (it.hasNext()) {
                    SelectionKey key = it.next();
                    it.remove();
                    if (!key.isValid())
                        continue;
                    if (key.isAcceptable())
                        accept();
                    else if (key.isReadable())
                        read(key);
                }
                tick();
            }
            print("Shutting down server...");
            socketChannel.close();
        } catch (IOException ex) {
            print("Server stopped: " + ex);
        }
    }

    private void accept() throws IOException {
        SocketChannel sc = socketChannel.accept();
        if (sc == null)
            return;
        sc.configureBlocking(false);
        sc.socket().setTcpNoDelay(true);
        if (clientHandler.connect(sc) == null) {
            sc.close();
            return;
        }
        sc.register(selector, SelectionKey.OP_READ);
    }

    private void read(SelectionKey key) {
        SocketChannel sc = (SocketChannel) key.channel();
        ClientHandler.Client c = clientHandler.get(sc);
        int n;
        try {
            buffer.clear();
            n = sc.read(buffer);
        } catch (IOException e) {
            n = -1;
        }
        if (n < 0 || c == null) { // socket closed or broken
            key.cancel();
            if (c != null)
                clientHandler.remove(c);
            else
                try { sc.close(); } catch (IOException e) { /* gone */ }
            return;
        }
        c.inbound.append(new String(buffer.array(), 0, n, StandardCharsets.UTF_8));
        String stream = c.inbound.toString();
        String[] packets = Packet.packets(stream);
        String rest = Packet.remainder(stream);
        c.inbound.setLength(0);
        c.inbound.append(rest);
        if (rest.length() > Packet.MAX_LENGTH) { // an endless packet: not one of ours
            print("Client " + c.id + " sent an oversized packet.");
            clientHandler.remove(c);
            return;
        }
        for (String s : packets) {
            if (clientHandler.get(c.id) != c)
                return; // disconnected while handling an earlier packet
            packetHandler.handle(new Packet(s), c);
        }
    }

    /* once a second: server clock, a check-alive poll every minute, expire old polls */
    private void tick() {
        long cur = System.currentTimeMillis();
        clientHandler.expirePolls();
        server.game.Rooms.tick(cur);
        if (cur - lastTime < 1000)
            return;
        lastTime = cur;
        t_sec++;
        if (t_sec >= 60) {
            clientHandler.checkAlivePoll(); //poll every 60 seconds to check for disconnected clients
            t_sec = 0;
            t_min++;
            if (t_min >= 60) {
                t_min = 0;
                t_hr++;
            }
        }
    }

    /* console commands are typed into the terminal the server runs in.
       they are read on their own thread and run on it; the handlers only send packets. */
    private void startConsole() {
        Thread t = new Thread(new Runnable() {
            public void run() {
                BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
                try {
                    String line;
                    while ((line = br.readLine()) != null) {
                        line = line.trim();
                        if (line.isEmpty())
                            continue;
                        try {
                            if (line.startsWith("kick ")) {
                                clientHandler.disconnect(Integer.parseInt(line.split(" ")[1]));
                            } else if (line.equalsIgnoreCase("connections")) {
                                System.out.println("Number of active clients: " + clientHandler.numConnects());
                            } else if (line.equalsIgnoreCase("stop")) {
                                killServer = true;
                                selector.wakeup();
                            } else {
                                commandHandler.processText(line);
                            }
                        } catch (RuntimeException e) {
                            System.out.println("Bad command: " + e);
                        }
                    }
                } catch (IOException e) { /* no terminal */ }
            }
        }, "game2018-console");
        t.setDaemon(true);
        t.start();
    }

    public void print(String s) {
        System.out.println("[Server]" + s);
    }

    public String serverTime() {
        return t_hr + " hours " + t_min + " minutes " + t_sec + " seconds";
    }

    public int serverTimeSeconds() {
        return t_hr * 60 * 60 + t_min * 60 + t_sec;
    }
}
