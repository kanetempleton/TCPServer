/*
    THE FLOOR IS LAVA: one game, with its own world, its own players and its
    own clock. Written by Kane Templeton, 2026.

    The multiplayer room also sends, with its roster:
        VOTES <id> <player id>:<world 1-8>;...   who voted for which world (or NONE)

    There is one multiplayer room, which everyone who picks Multiplayer joins,
    and a room of its own for every single player (Rooms.java).
 */
package server.game;

import java.util.ArrayList;
import java.util.List;

import server.Main;
import server.Packet;
import server.game.entity.player.Player;

public class Room {

    public final boolean solo;
    public final World world;
    public final Lava lava;
    public final Hazards hazards;
    private final List<Player> players = new ArrayList<>();

    Room(boolean solo) {
        this.solo = solo;
        world = new World(this);
        lava = new Lava(this);
        hazards = new Hazards(this);
    }

    public List<Player> players() { return new ArrayList<>(players); }
    public int size() { return players.size(); }

    /* a player comes in: they get the world, the players, the game as it stands */
    void add(Player P) {
        players.add(P);
        P.room = this;
        Main.server.clientHandler.sendMessage(P.getServerID(), Packet.MODE, solo ? "SOLO" : "MULTI");
        world.join(P);
        if (!solo)
            message(P.getName() + " joined the lobby. " + players.size() + " here.");
        roster();
    }

    /* a player goes (back to the menu, or logged out); leaving a game counts as losing it */
    void remove(Player P) {
        world.leave(P);
        players.remove(P);
        P.vote = -1;
        P.room = null;
        if (!solo)
            message(P.getName() + " left. " + players.size() + " here.");
        roster();
    }

    /** a line in everyone's chat box */
    public void message(String text) {
        for (Player p : players)
            Main.server.clientHandler.sendText(p.getServerID(), text);
    }

    public void send(String type, String data) {
        for (Player p : players)
            Main.server.clientHandler.sendMessage(p.getServerID(), type, data);
    }

    /* who's in the multiplayer lobby, and whether they're ready (R), not yet (N) or watching (S) */
    public void roster() {
        if (solo)
            return;
        StringBuilder b = new StringBuilder();
        for (Player p : players)
            b.append(b.length() == 0 ? "" : ";").append(p.getGameID()).append(':').append(p.spectating ? 'S' : p.ready ? 'R' : 'N');
        send(Packet.ROSTER, b.length() == 0 ? "NONE" : b.toString());
        // and who voted for which world, in its own packet so older clients still read the roster
        StringBuilder v = new StringBuilder();
        for (Player p : players)
            if (p.vote >= 0)
                v.append(v.length() == 0 ? "" : ";").append(p.getGameID()).append(':').append(p.vote + 1);
        send(Packet.VOTES, v.length() == 0 ? "NONE" : v.toString());
    }
}
