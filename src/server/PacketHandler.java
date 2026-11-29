/*
    Handle incoming packets
    Written by Kane Templeton Dec 22, 2018
 */
package server;

import server.game.Lava;
import server.game.World;
import server.game.entity.player.Player;
import server.game.login.LoginHandler;
import server.game.login.User;

public class PacketHandler {

    public PacketHandler() {
    }

    /* handle(P, from):
        act on one packet. "from" is the client whose socket it arrived on;
        a packet that claims to be from anyone else is ignored.
    */
    public void handle(Packet P, ClientHandler.Client from) {
        if (!P.isValid()) {
            print("Malformed packet from client " + from.id + " ignored.");
            return;
        }
        if (P.getPacketID() != from.id) {
            print("Client " + from.id + " sent a packet as " + P.getPacketID() + "; ignored.");
            return;
        }
        String type = P.getType();
        if (type.equalsIgnoreCase(Packet.DISCONNECT)) {
            Main.server.clientHandler.disconnect(from.id);
        } else if (type.equalsIgnoreCase(Packet.LOGIN)) {
            String[] words = P.getText().split(";;", 2);
            if (words.length < 2 || words[0].trim().isEmpty() || words[1].isEmpty()) {
                Main.server.clientHandler.sendMessage(from.id, Packet.LOGIN_REJECT, "Enter a username and password.");
                return;
            }
            print("Login request from " + from.id + ": " + words[0].trim());
            LoginHandler.check(new User(words[0].trim(), words[1], from.id));
        } else if (type.equalsIgnoreCase(Packet.GUEST)) {
            print("Guest login from " + from.id);
            LoginHandler.guest(from.id);
        } else if (type.equalsIgnoreCase(Packet.POLL)) {
            Main.server.clientHandler.checkResponse(from.id, P.getText());
        } else if (type.equalsIgnoreCase(Packet.MOVE) || type.equalsIgnoreCase(Packet.CHAT) || type.equalsIgnoreCase(Packet.PICK)) {
            Player p = from.username == null ? null : Main.game.playerHandler.get(from.id);
            if (p == null)
                return; // the world is for logged-in players only
            if (type.equalsIgnoreCase(Packet.MOVE))
                World.move(p, P.getText().trim().toUpperCase());
            else if (type.equalsIgnoreCase(Packet.PICK))
                Lava.pick(p, P.getText());
            else
                World.chat(p, P.getText());
        } else if (type.equalsIgnoreCase(Packet.TEXT)) {
            print("Client " + from.id + " says: " + P.getText());
        }
    }

    public void print(String x) {
        System.out.println("[Packet Handler]" + x);
    }
}
