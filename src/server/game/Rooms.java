/*
    THE FLOOR IS LAVA: who's playing where. Written by Kane Templeton, 2026.

    After logging in you're at the menu, in no room. Single player makes you a
    room of your own; Multiplayer puts you in the one shared lobby.

    Packets:
        client -> server
            MODE     <id> SOLO|MULTI|MENU    play alone, join the multiplayer lobby, or go back to the menu
            READY    <id> 1|0                in the multiplayer lobby: ready to play, or not yet
            SPECTATE <id> 1|0                in the multiplayer lobby: just watch, or play after all
        server -> client
            MODE     <id> MENU <players in the multiplayer lobby> <1 if its game is on>
            MODE     <id> SOLO|MULTI         you're in a game of your own, or in the lobby (the world follows)
            ROSTER   <id> <player id>:<R|N|S>;...   the lobby: ready, not ready, spectating (or NONE)
 */
package server.game;

import java.util.ArrayList;
import java.util.List;

import server.Main;
import server.Packet;
import server.game.entity.player.Player;

public class Rooms {

    public static final Room multi = new Room(false);
    private static final List<Room> solos = new ArrayList<>();

    /* just logged in: the menu */
    public static void loggedIn(Player P) {
        menu(P);
    }

    public static void loggedOut(Player P) {
        leave(P);
    }

    /* MODE: SOLO, MULTI or MENU */
    public static void choose(Player P, String mode) {
        switch (mode.trim().toUpperCase()) {
            case "SOLO":
                leave(P);
                Room r = new Room(true);
                solos.add(r);
                r.add(P);
                break;
            case "MULTI":
                if (P.room == multi)
                    return;
                leave(P);
                multi.add(P);
                menus();
                break;
            case "MENU":
                leave(P);
                menu(P);
                break;
            default:
        }
    }

    private static void leave(Player P) {
        Room r = P.room;
        if (r == null)
            return;
        r.remove(P);
        if (r.solo)
            solos.remove(r);
        else
            menus();
    }

    private static void menu(Player P) {
        Main.server.clientHandler.sendMessage(P.getServerID(), Packet.MODE, "MENU " + multi.size() + " " + (multi.lava.running() ? 1 : 0));
    }

    /* everyone at the menu sees how many are in the lobby */
    static void menus() {
        for (Player p : Main.game.playerHandler.players())
            if (p.room == null)
                menu(p);
    }

    /* tick(now): every game's clock */
    public static void tick(long now) {
        multi.lava.tick(now);
        for (Room r : new ArrayList<>(solos))
            r.lava.tick(now);
    }
}
