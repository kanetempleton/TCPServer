/*
    Handle login requests from clients
    Written by Kane Templeton Jan 17, 2019

    Accounts are files: data/users/<name>.txt. In 2019 the file held the
    password itself. It now holds a salted PBKDF2 hash, and a file from the
    old days is converted the first time its owner logs in.
 */
package server.game.login;

import java.io.File;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import server.ClientHandler;
import server.Main;
import server.Packet;
import server.game.World;
import server.game.entity.player.Player;
import server.util.FileHandler;

public class LoginHandler {

    public static final int MAX_ATTEMPTS_PER_CONNECTION = 5;
    public static final int MAX_ACCOUNTS = 5000;
    private static final int ITERATIONS = 60000;
    private static final SecureRandom random = new SecureRandom();

    public static void check(User U) {
        String user = U.getUsername();
        String pass = U.getPassword();
        int from = U.fromClientID();
        ClientHandler handler = Main.server.clientHandler;
        ClientHandler.Client c = handler.get(from);
        if (c == null)
            return;
        if (c.username != null) {
            handler.sendMessage(from, Packet.LOGIN_ACCEPT, "Already logged in.");
            return;
        }
        // the username becomes a file name, so only plain characters are allowed
        if (!user.matches("[A-Za-z0-9_]{1,12}") || pass.length() > 40) {
            handler.sendMessage(from, Packet.LOGIN_REJECT, "Usernames are up to 12 letters, digits or underscores.");
            return;
        }
        if (++c.loginAttempts > MAX_ATTEMPTS_PER_CONNECTION) {
            handler.sendMessage(from, Packet.LOGIN_REJECT, "Too many attempts.");
            handler.disconnect(from);
            return;
        }
        if (user.toLowerCase().startsWith("guest") && !new File(accountPath(user)).exists()) {
            handler.sendMessage(from, Packet.LOGIN_REJECT, "Names starting with Guest are for guests.");
            return;
        }
        if (Main.game.playerHandler.isOnline(user)) {
            handler.sendMessage(from, Packet.LOGIN_REJECT, "That account is already logged in.");
            return;
        }
        File charFile = new File(accountPath(user));
        if (!charFile.exists()) {
            String[] existing = charFile.getParentFile().list();
            if (existing != null && existing.length >= MAX_ACCOUNTS) {
                handler.sendMessage(from, Packet.LOGIN_REJECT, "No new accounts can be created right now.");
                return;
            }
            System.out.println("Creating new account for user " + user);
            createAccount(user, pass);
            handler.sendMessage(from, Packet.LOGIN_ACCEPT, "New account created.");
            login(new Player(user, from), c);
            return;
        }
        String stored = FileHandler.loadFileAsString(accountPath(user)).split("\n")[0].trim(); // line 2 is the position
        boolean ok;
        if (stored.startsWith("pbkdf2$")) {
            ok = matches(pass, stored);
        } else {
            ok = MessageDigest.isEqual(pass.getBytes(), stored.getBytes()); // a 2019 plain-text file
            if (ok)
                createAccount(user, pass); // rewrite it hashed (position starts over at the spawn)
        }
        if (ok) {
            handler.sendMessage(from, Packet.LOGIN_ACCEPT, "Welcome back.");
            login(new Player(user, from), c);
        } else {
            handler.sendMessage(from, Packet.LOGIN_REJECT, "Invalid password.");
        }
    }

    /* guest(from): play without an account. You get a name like Guest4821; nothing
       is saved, and a record you set goes under that name, not one you chose. */
    public static void guest(int from) {
        ClientHandler handler = Main.server.clientHandler;
        ClientHandler.Client c = handler.get(from);
        if (c == null)
            return;
        if (c.username != null) {
            handler.sendMessage(from, Packet.LOGIN_ACCEPT, "Already logged in.");
            return;
        }
        String name;
        do {
            name = "Guest" + (1000 + random.nextInt(9000));
        } while (Main.game.playerHandler.isOnline(name) || new File(accountPath(name)).exists());
        Player P = new Player(name, from);
        P.guest = true;
        handler.sendMessage(from, Packet.LOGIN_ACCEPT, "Playing as " + name + ".");
        login(P, c);
        handler.sendText(from, "You're " + name + ". Log in with a name and password to put your own name on the records.");
    }

    public static void createAccount(String user, String pass) {
        FileHandler.writeFile(accountPath(user), hash(pass));
    }

    private static String accountPath(String user) {
        return Main.server.dataDirectory + "/users/" + user.toLowerCase() + ".txt";
    }

    private static void login(Player P, ClientHandler.Client c) {
        c.username = P.getName();
        Main.game.playerHandler.add(P);
        World.join(P);
        Main.server.clientHandler.messageToPlayers(P.getName() + " has logged in. " + Main.server.clientHandler.playersOnline() + " online.");
    }

    private static String hash(String password) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        return "pbkdf2$" + ITERATIONS + "$" + Base64.getEncoder().encodeToString(salt) + "$" + Base64.getEncoder().encodeToString(pbkdf2(password, salt, ITERATIONS));
    }

    private static boolean matches(String password, String stored) {
        String[] p = stored.split("\\$");
        if (p.length != 4)
            return false;
        try {
            return MessageDigest.isEqual(Base64.getDecoder().decode(p[3]), pbkdf2(password, Base64.getDecoder().decode(p[2]), Integer.parseInt(p[1])));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) {
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(password.toCharArray(), salt, iterations, 256)).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
