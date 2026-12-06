/*
    A player of the game.
    Contains all character information and handling.
    Written by Kane Templeton Jan 17, 2019
 */
package server.game.entity.player;

import server.Main;
import server.game.entity.Entity;

public class Player extends Entity {

    private final String playerName;
    private final int serverID;
    private int worldID;
    private int entitySlot;
    public long lastMove, lastChat; // rate limits, see World
    public boolean alive, inGame;   // THE FLOOR IS LAVA: playing this game, and still alive
    public int roundsSurvived;
    public server.game.Room room;   // the game they're in; null at the menu
    public int vote = -1;   // the world (0 to 5) this player voted for in the multiplayer lobby, or -1
    public boolean ready, spectating, autoSpectate;   // the multiplayer lobby (spectating by choice, or because they came in mid-game)
    public boolean guest;           // logged in without an account: nothing is saved
    public char lastDir;            // the last way they tried to walk, and when (pushing back, World.move)
    public long lastDirAt;
    public char slideDir;           // sliding on ice this way, 0 if not
    public int ammo;                // the moon: shots left in your blaster (Hazards)
    public double water = 100;      // the desert: 100 is fully hydrated, 0 is dead of thirst (Hazards)
    public int waterSent = -1;      // the last water level they were told
    public boolean leftHouse;       // Pac-Man: out of the ghost house, and can't go back in
    public long reverseUntil;       // Chaos: walking goes the opposite way until then
    public long slowUntil;          // Chaos: time drags for them, every step takes twice as long, until then
    public boolean portalLock;      // Chaos: just came out of a portal; it won't send them back until they step
    public long lastFire;
    public int abductedBy;          // the moon: the UFO beaming you up (its npc id), 0 if none
    public long abductEnds, lastMash;
    public int mashes;              // presses toward the 50 that get you out of the beam
    public long slideNext;

    public Player(String name, int sID) {
        super(Main.game.entityManager.getIndex());
        playerName = name;
        serverID = sID;
        loadAccountInformation();
        entitySlot = Main.game.entityManager.add(this);
    }

    private void loadAccountInformation() {
        posX = 0;
        posY = 0;
    }

    public String getName() { return playerName; }
    public int getServerID() { return serverID; }
    public int getGameID() { return worldID; }
    public int getEntitySlot() { return entitySlot; }

    public void setPosition(int x, int y) {
        posX = x;
        posY = y;
    }

    public void setGameID(int id) {
        worldID = id;
    }
}
