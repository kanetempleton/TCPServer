/*
    A packet: one message between client and server.

    On the wire a packet is text:

        [%[ <data length, 4 digits> <type length> <TYPE> <data> ]%]

    and <data> always starts with a number and a space. From a client that
    number is the id the server gave it; from the server it is the id of the
    client being addressed. The rest of the data is the packet's text.

    Written by Kane Templeton Dec 2018
    2026: parsing no longer trusts its input; a malformed packet is rejected
    instead of throwing.
 */
package server;

import java.util.ArrayList;

public class Packet {

    public static final String TEXT = "TEXT";
    public static final String CONNECT = "CONNECT";
    public static final String DISCONNECT = "DCONNECT";
    public static final String POLL = "POLL";
    public static final String LOGIN = "LOGIN";
    public static final String LOGIN_ACCEPT = "WELCOME";
    public static final String LOGIN_REJECT = "REJECT";
    // added in 2026, for the world (see game/World.java)
    public static final String MOVE = "MOVE";
    public static final String CHAT = "CHAT";
    public static final String YOU = "YOU";
    public static final String MAP = "MAP";
    public static final String PLAYER = "PLAYER";
    public static final String LEAVE = "LEAVE";
    // THE FLOOR IS LAVA (see game/Lava.java)
    public static final String PHASE = "PHASE";
    public static final String TILES = "TILES";
    public static final String ALIVE = "ALIVE";
    public static final String OVER = "OVER";
    public static final String WORLD = "WORLD";     // the six worlds (2026)
    public static final String PICK = "PICK";
    public static final String NPC = "NPC";
    public static final String FX = "FX";
    public static final String HOT = "HOT";
    public static final String GUEST = "GUEST";
    public static final String MODE = "MODE";       // single player, multiplayer, the menu (2026)
    public static final String READY = "READY";
    public static final String SPECTATE = "SPECTATE";
    public static final String ROSTER = "ROSTER";
    public static final String VOTES = "VOTES";     // the multiplayer lobby's votes for the next world
    public static final String FIRE = "FIRE";       // the moon: fire your blaster
    public static final String MASH = "MASH";       // the moon: one press toward escaping a UFO's beam
    public static final String AMMO = "AMMO";       // the moon: how many shots your blaster has left
    public static final String WATER = "WATER";     // the desert: how much water you have left, 0 to 100 (to you only)
    public static final String RECORDS = "RECORDS"; // every world's records and who holds them
    public static final String DOTS = "DOTS";       // Pac-Man: the dots and power pellets left

    public static final String OPEN = "[%[", CLOSE = "]%]";
    /** Longest packet the server will accept, in characters. */
    public static final int MAX_LENGTH = 1024;

    private String packetType, packetData;
    private boolean valid = true;

    public Packet(String type, String data) {
        packetType = type;
        packetData = data;
    }

    /** Parse the text of one packet, as returned by {@link #packets}. Check {@link #isValid()} afterwards. */
    public Packet(String packetText) {
        packetType = "";
        packetData = "";
        try {
            // "[%[ 0012 4 TEXT 3 hello ]%]"
            String body = packetText.substring(OPEN.length() + 1, packetText.length() - CLOSE.length());
            String[] words = body.split(" ", 4);
            int typeLength = Integer.parseInt(words[1]);
            packetType = words[2];
            packetData = words[3];
            if (typeLength != packetType.length() || packetType.isEmpty())
                valid = false;
        } catch (RuntimeException e) {
            valid = false;
        }
    }

    public boolean isValid() { return valid; }

    /** The id at the start of the data, or -1 if there isn't one. */
    public int getPacketID() {
        try {
            return Integer.parseInt(packetData.split(" ")[0]);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** The data after the id, without the trailing space the wire format adds. */
    public String getText() {
        int space = packetData.indexOf(' ');
        if (space < 0)
            return "";
        String t = packetData.substring(space + 1);
        return t.endsWith(" ") ? t.substring(0, t.length() - 1) : t;
    }

    public String getType() { return packetType; }
    public String getData() { return packetData; }
    public void setType(String s) { packetType = s; }
    public void setData(String s) { packetData = s; }
    public int length() { return toString().length(); }
    public int dataLength() { return packetData.length(); }

    public String toString() {
        return OPEN + " " + String.format("%04d", packetData.length()) + " " + packetType.length() + " " + packetType + " " + packetData + " " + CLOSE;
    }

    /**
     * Split a stream of text into the complete packets it contains. TCP can
     * deliver half a packet or several at once, so the caller keeps whatever
     * is left over (see {@link #remainder}) and adds the next read to it.
     */
    public static String[] packets(String stream) {
        ArrayList<String> out = new ArrayList<>();
        int at = 0;
        while (true) {
            int open = stream.indexOf(OPEN, at);
            if (open < 0)
                break;
            int close = stream.indexOf(CLOSE, open + OPEN.length());
            if (close < 0)
                break;
            out.add(stream.substring(open, close + CLOSE.length()));
            at = close + CLOSE.length();
        }
        return out.toArray(new String[0]);
    }

    /** What is left of a stream after its complete packets: the start of a packet still arriving, or nothing. */
    public static String remainder(String stream) {
        int lastClose = stream.lastIndexOf(CLOSE);
        int from = lastClose < 0 ? 0 : lastClose + CLOSE.length();
        int open = stream.indexOf(OPEN, from);
        if (open >= 0)
            return stream.substring(open);
        // keep a possible partial "[%[" at the very end
        String tail = stream.substring(Math.max(from, stream.length() - 2));
        return tail.startsWith("[") ? tail : (tail.endsWith("[") ? "[" : "");
    }

    public static void test() {
        String two = "[%[ 0035 4 TEXT 1 Hello. Are you getting my message? ]%][%[ 0010 4 TEXT 1 second ]%][%[ 0004 4 TE";
        for (String s : packets(two))
            System.out.println(new Packet(s).getText());
        System.out.println("left over: " + remainder(two));
    }
}
