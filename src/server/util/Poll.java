/*
    message to send to all clients and expect a certain response
    Written by Kane Templeton Jan 21, 2019
 */
package server.util;

import java.util.HashSet;

import server.ClientHandler;
import server.Main;
import server.Packet;

public class Poll {

    public static int pollidcounter = 0;

    private final String sendMsg;
    private final long timeToRespond, createdAt;
    private final HashSet<Integer> asked = new HashSet<>();
    private final HashSet<Integer> answered = new HashSet<>();
    private final int pollID;

    public Poll(String msg, long respond) {
        sendMsg = msg;
        pollID = pollidcounter++;
        if (pollidcounter >= 1000000)
            pollidcounter = 0;
        createdAt = System.currentTimeMillis();
        timeToRespond = createdAt + respond;
        for (int i = 0; i < ClientHandler.maxId; i++) {
            if (Main.server.clientHandler.get(i) != null) {
                asked.add(i);
                Main.server.clientHandler.sendMessage(i, Packet.POLL, pollID + " " + msg);
            }
        }
    }

    /** takeResponse(id,response):
     * check response from client <id>
     * if the response matches what it is expected to be,
     * mark the respective ID as having completed the poll
    */
    public void takeResponse(int id, String response) {
        if (response.equals(response(sendMsg)))
            answered.add(id);
    }

    /** expire():
     * called after <timeToRespond> milliseconds
     * after a poll's creation;
     * disconnects the clients that were asked and have not responded.
    */
    public void expire() {
        for (int id : asked) {
            ClientHandler.Client c = Main.server.clientHandler.get(id);
            // a client that connected after the poll went out reuses the id but was never asked
            if (!answered.contains(id) && c != null && c.connectedAt <= createdAt) {
                Main.server.print("Client " + id + " did not answer poll " + pollID + ".");
                Main.server.clientHandler.remove(c);
            }
        }
    }

    public boolean equals(Poll P) { return P.pollID == this.pollID; }
    public long expireTime() { return timeToRespond; }
    public int pollID() { return pollID; }

    /* response(msg):
        the response that should be received from clients
        after polling "msg"
    */
    private static String response(String msg) {
        if (msg.equalsIgnoreCase("ALIVE"))
            return "HELLO";
        return "REJECT";
    }
}
