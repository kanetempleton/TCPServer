/*
    Manage all entities on server
    Written by Kane Templeton Jan 17, 2019
 */
package server.game.entity;

public class EntityManager {

    public static final int MAX_NUMBER_OF_ENTITIES = 10000;
    private final Entity[] entities = new Entity[MAX_NUMBER_OF_ENTITIES];
    private int curIndex;

    /** Store an entity in the first free slot and return the slot, or -1 if there is none. */
    public synchronized int add(Entity E) {
        for (int i = 0; i < MAX_NUMBER_OF_ENTITIES; i++) {
            int slot = (curIndex + i) % MAX_NUMBER_OF_ENTITIES;
            if (entities[slot] == null) {
                entities[slot] = E;
                curIndex = slot + 1;
                return slot;
            }
        }
        return -1;
    }

    public synchronized void remove(int i) {
        if (i >= 0 && i < MAX_NUMBER_OF_ENTITIES)
            entities[i] = null;
    }

    public synchronized Entity get(int i) {
        return i >= 0 && i < MAX_NUMBER_OF_ENTITIES ? entities[i] : null;
    }

    public int getIndex() { return curIndex; }
}
