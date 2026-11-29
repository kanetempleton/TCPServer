/*
    Methods dealing with connected clients
    Written by Kane Templeton Dec 20, 2018
    2026: ids are recycled, every client has its own input buffer, and a
    packet is only accepted from the socket its id belongs to.
 */
package server;

import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;

import server.util.Poll;

public class ClientHandler {

    /** One connected client. */
    public static class Client {
        public final int id;
        public final SocketChannel channel;
        /** Text received that is not yet a whole packet. */
        public final StringBuilder inbound = new StringBuilder();
        /** Set once the client has logged in. */
        public String username;
        public int loginAttempts;
        public final long connectedAt = System.currentTimeMillis();

        Client(int id, SocketChannel ch) {
            this.id = id;
            channel = ch;
        }
    }

    public static final int MAX_CONNECTIONS = 1000;
    public static int maxId, numConnects;

    private final Client[] client = new Client[MAX_CONNECTIONS];
    private final HashMap<SocketChannel, Client> byChannel = new HashMap<>();
    public HashMap<Integer, Poll> activePolls = new HashMap<>();
    public ArrayList<Integer> recycledIDs = new ArrayList<>();
    private int nextId;

    public ClientHandler() {
        maxId = 0;
        numConnects = 0;
    }

    /* connect(sc):
        registers a new socket with the server and tells it its id
    */
    public Client connect(SocketChannel sc) {
        if (numConnects >= MAX_CONNECTIONS) {
            Main.server.print("Server is full. Connection refused.");
            write(sc, new Packet(Packet.TEXT, "9999 REJECT"));
            return null;
        }
        int id = recycledIDs.isEmpty() ? nextId++ : recycledIDs.remove(0);
        Client c = new Client(id, sc);
        client[id] = c;
        byChannel.put(sc, c);
        numConnects++;
        if (nextId > maxId)
            maxId = nextId;
        Main.server.print("Got connection; assigned server ID " + id + " to " + sc.socket().getRemoteSocketAddress());
        sendMessage(id, Packet.CONNECT, "ACCEPT " + id);
        return c;
    }

    /* disconnect(id):
        tells a client goodbye and closes its socket
    */
    public void disconnect(int id) {
        Client c = get(id);
        if (c == null)
            return;
        sendMessage(id, Packet.DISCONNECT, "OK");
        remove(c);
    }

    /* remove(c):
        closes a client's socket and frees its id, without saying goodbye.
        used when the socket is already dead
    */
    public void remove(Client c) {
        if (c == null || client[c.id] != c)
            return;
        Main.server.print("Disconnecting " + c.id + (c.username != null ? " (" + c.username + ")" : ""));
        client[c.id] = null;
        byChannel.remove(c.channel);
        recycledIDs.add(c.id);
        numConnects--;
        try {
            c.channel.close();
        } catch (IOException e) { /* already closed */ }
        if (c.username != null) {
            server.game.entity.player.Player p = Main.game.playerHandler.get(c.id);
            if (p != null)
                server.game.World.leave(p);
            Main.game.playerHandler.remove(c.id);
            String name = c.username;
            c.username = null;
            messageToPlayers(name + " has logged out. " + playersOnline() + " online.");
        }
    }

    public Client get(int id) {
        return id >= 0 && id < MAX_CONNECTIONS ? client[id] : null;
    }

    public Client get(SocketChannel sc) {
        return byChannel.get(sc);
    }

    public Socket getClient(int id) {
        Client c = get(id);
        return c == null ? null : c.channel.socket();
    }

    public int numConnects() { return numConnects; }

    public int playersOnline() {
        int n = 0;
        for (int i = 0; i < maxId; i++)
            if (client[i] != null && client[i].username != null)
                n++;
        return n;
    }

    // ------------------------------------------------------------ sending

    public void sendMessage(int to, String type, String mes) {
        Client c = get(to);
        if (c != null)
            write(c.channel, new Packet(type, to + " " + mes));
    }

    public void sendText(int to, String mes) {
        sendMessage(to, Packet.TEXT, mes);
    }

    public void messageToAll(String type, String mes) {
        for (int i = 0; i < maxId; i++)
            sendMessage(i, type, mes);
    }

    /** Send a TEXT packet to everyone who is logged in. */
    public void messageToPlayers(String mes) {
        for (int i = 0; i < maxId; i++)
            if (client[i] != null && client[i].username != null)
                sendMessage(i, Packet.TEXT, mes);
    }

    private void write(SocketChannel sc, Packet p) {
        ByteBuffer buf = ByteBuffer.wrap(p.toString().getBytes(StandardCharsets.UTF_8));
        try {
            // packets are tiny; if a client's socket stays full it isn't reading and gets dropped by the next poll
            for (int tries = 0; buf.hasRemaining() && tries < 20; tries++)
                if (sc.write(buf) == 0)
                    Thread.yield();
        } catch (IOException e) {
            // the read side notices the dead socket and removes the client
        }
    }

    // -------------------------------------------------------------- polls

    /* checkAlivePoll():
        polls all clients to see if they are still connected to the server
        clients that do not answer are disconnected
    */
    public void checkAlivePoll() {
        poll("ALIVE", 10000);
    }

    /** poll(msg,tRespond):
     * sends a message to all clients. clients must respond within specified time
     *
     * @param msg: message to broadcast in the poll
     * @param tRespond: number of milliseconds before the poll expires (must be responded to by then)
    */
    public void poll(String msg, long tRespond) {
        if (numConnects == 0)
            return;
        Poll p = new Poll(msg, tRespond);
        activePolls.put(p.pollID(), p);
    }

    public void checkResponse(int from, String pollResponse) {
        String[] words = pollResponse.split(" ", 2);
        try {
            Poll p = activePolls.get(Integer.parseInt(words[0]));
            if (p != null && words.length == 2)
                p.takeResponse(from, words[1]);
        } catch (NumberFormatException e) { /* not a poll answer */ }
    }

    /** Expire polls whose time is up, disconnecting the clients that never answered. */
    public void expirePolls() {
        long now = System.currentTimeMillis();
        Iterator<Poll> it = activePolls.values().iterator();
        while (it.hasNext()) {
            Poll p = it.next();
            if (now >= p.expireTime()) {
                it.remove();
                p.expire();
            }
        }
    }
}
