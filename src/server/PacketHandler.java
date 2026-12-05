/*
    Handle incoming packets
    Written by Kane Templeton Dec 22, 2018
 */
package server;

import server.game.Rooms;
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
        } else if (type.equalsIgnoreCase(Packet.MODE)) {
            Player p = from.username == null ? null : Main.game.playerHandler.get(from.id);
            if (p != null)
                Rooms.choose(p, P.getText());
        } else if (type.equalsIgnoreCase(Packet.MOVE) || type.equalsIgnoreCase(Packet.CHAT) || type.equalsIgnoreCase(Packet.PICK)
                || type.equalsIgnoreCase(Packet.READY) || type.equalsIgnoreCase(Packet.SPECTATE)
                || type.equalsIgnoreCase(Packet.FIRE) || type.equalsIgnoreCase(Packet.MASH)) {
            Player p = from.username == null ? null : Main.game.playerHandler.get(from.id);
            if (p == null || p.room == null)
                return; // the world is for logged-in players in a game
            String text = P.getText().trim();
            if (type.equalsIgnoreCase(Packet.MOVE))
                p.room.world.move(p, text.toUpperCase());
            else if (type.equalsIgnoreCase(Packet.PICK))
                p.room.lava.pick(p, text);
            else if (type.equalsIgnoreCase(Packet.READY))
                p.room.lava.ready(p, text.equals("1"));
            else if (type.equalsIgnoreCase(Packet.SPECTATE))
                p.room.lava.spectate(p, text.equals("1"));
            else if (type.equalsIgnoreCase(Packet.FIRE))
                p.room.hazards.fire(p);
            else if (type.equalsIgnoreCase(Packet.MASH))
                p.room.hazards.mash(p);
            else
                p.room.world.chat(p, P.getText());
        } else if (type.equalsIgnoreCase(Packet.TEXT)) {
            print("Client " + from.id + " says: " + P.getText());
        }
    }

    public void print(String x) {
        System.out.println("[Packet Handler]" + x);
    }
}
