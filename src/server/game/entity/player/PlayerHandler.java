/*
    Handle actively logged in players
    Written by Kane Templeton Jan 17, 2019
 */
package server.game.entity.player;

import java.util.ArrayList;
import java.util.List;

import server.Main;

public class PlayerHandler {

    public static final int MAX_NUMBER_OF_PLAYERS = 2000;
    private final Player[] players = new Player[MAX_NUMBER_OF_PLAYERS];
    private int count;

    public synchronized void add(Player P) {
        for (int i = 0; i < MAX_NUMBER_OF_PLAYERS; i++) {
            if (players[i] == null) {
                players[i] = P;
                P.setGameID(i);
                count++;
                System.out.println("Logging in client " + P.getServerID() + " as player " + P.getGameID() + " (" + P.getName() + ")");
                return;
            }
        }
    }

    /** The player client {@code serverID} is playing, or null. */
    public synchronized Player get(int serverID) {
        for (Player p : players)
            if (p != null && p.getServerID() == serverID)
                return p;
        return null;
    }

    public synchronized List<Player> players() {
        List<Player> out = new ArrayList<>();
        for (Player p : players)
            if (p != null)
                out.add(p);
        return out;
    }

    /** Log out the player that client {@code serverID} was playing, if any. */
    public synchronized void remove(int serverID) {
        for (int i = 0; i < MAX_NUMBER_OF_PLAYERS; i++) {
            if (players[i] != null && players[i].getServerID() == serverID) {
                Main.game.entityManager.remove(players[i].getEntitySlot());
                players[i] = null;
                count--;
            }
        }
    }

    public synchronized boolean isOnline(String name) {
        for (Player p : players)
            if (p != null && p.getName().equalsIgnoreCase(name))
                return true;
        return false;
    }

    public int getIndex() { return count; }
}
