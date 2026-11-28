/*
    The game engine.
    Thread that runs concurrently with the server
    Written by Kane Templeton Jan 7, 2019
 */
package server.game;

import server.game.entity.EntityManager;
import server.game.entity.player.PlayerHandler;

public class Game implements Runnable {

    public static final int TICK_MS = 600;

    public EntityManager entityManager;
    public PlayerHandler playerHandler;
    private long ticks;

    public Game() {
        entityManager = new EntityManager();
        playerHandler = new PlayerHandler();
    }

    /* run():
        game loop. called when this thread is started.
        there is no gameplay to advance yet, so a tick only counts itself,
        but it sleeps between ticks instead of spinning a CPU core as the 2019 loop did.
    */
    public void run() {
        while (true) {
            ticks++;
            try {
                Thread.sleep(TICK_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    public long ticks() { return ticks; }
}
