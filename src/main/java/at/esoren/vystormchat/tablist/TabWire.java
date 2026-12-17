package at.esoren.vystormchat.tablist;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The messages servers exchange over Core's network channel {@code vystormchat:tab}. A snapshot is the full list of a
 * server's visible players; "bye" says the server is stopping; "request" asks the others to send a snapshot now (a
 * server that just connected). Anything that does not parse is dropped: the payload comes from the network and is
 * never trusted for sizes or lengths.
 * May be used on any thread.
 * Internal, not API.
 */
public final class TabWire {
    /** Internal, not API. */
    public static final String CHANNEL = "vystormchat:tab";
    static final int VERSION = 1;
    static final int MAX_PLAYERS = 500;
    static final int MAX_TEXT = 256;

    enum Type { SNAPSHOT, BYE, REQUEST }

    /** A decoded message; {@code players} is empty for everything but a snapshot. */
    record Message(Type type, List<TabEntry> players) {}

    private TabWire() {}

    static byte[] snapshot(List<TabEntry> players) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(Type.SNAPSHOT.ordinal());
            int count = Math.min(players.size(), MAX_PLAYERS);
            out.writeShort(count);
            for (int i = 0; i < count; i++) {
                TabEntry player = players.get(i);
                out.writeLong(player.id().getMostSignificantBits());
                out.writeLong(player.id().getLeastSignificantBits());
                text(out, player.name());
                text(out, player.group());
                text(out, player.prefix());
                text(out, player.suffix());
                text(out, player.world());
                out.writeShort(player.ping());
            }
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return bytes.toByteArray();
    }

    static byte[] simple(Type type) { return new byte[] {(byte) VERSION, (byte) type.ordinal()}; }

    private static void text(DataOutputStream out, String value) throws IOException {
        String text = value == null ? "" : value;
        if (text.length() > MAX_TEXT) text = text.substring(0, MAX_TEXT);
        out.writeUTF(text);
    }

    /** The message, or null when the payload is not a valid message of this version. */
    static Message decode(byte[] payload) {
        if (payload == null || payload.length < 2 || payload.length > 1 << 20) return null;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            if (in.readUnsignedByte() != VERSION) return null;
            int type = in.readUnsignedByte();
            if (type < 0 || type >= Type.values().length) return null;
            if (Type.values()[type] != Type.SNAPSHOT) return new Message(Type.values()[type], List.of());
            int count = in.readUnsignedShort();
            if (count > MAX_PLAYERS) return null;
            List<TabEntry> players = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                UUID id = new UUID(in.readLong(), in.readLong());
                String name = read(in), group = read(in), prefix = read(in), suffix = read(in), world = read(in);
                int ping = in.readUnsignedShort();
                if (name.isBlank()) continue;
                players.add(new TabEntry(id, name, group, prefix, suffix, "", world, ping, true));
            }
            return new Message(Type.SNAPSHOT, players);
        } catch (IOException | RuntimeException broken) {
            return null;
        }
    }

    private static String read(DataInputStream in) throws IOException {
        String text = in.readUTF();
        return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
    }
}
