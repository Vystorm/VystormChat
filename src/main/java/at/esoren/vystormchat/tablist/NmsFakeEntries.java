package at.esoren.vystormchat.tablist;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.entity.Player;

/**
 * Fake tab entries through the server's player-info packets, found by reflection (Paper and Purpur from 1.20.5 and
 * Spigot with Mojang names at runtime; nothing here is compiled against server internals). The entry constructor
 * differs between versions (1.21.2 added the list order, 1.21.4 the hat flag), so its arguments are built from the
 * parameter types. If any name is missing, {@link #create} returns null and the module falls back to the footer list.
 * Server thread only.
 * Internal, not API.
 */
public final class NmsFakeEntries implements FakeEntries {
    private static final String P = "net.minecraft.network.protocol.game.";

    private final Logger log;
    private final Constructor<?> packet, entry, remove, profile;
    private final Class<?> actionClass;
    private final Method vanilla;
    private final Object survival;
    private final boolean ordered;
    private boolean failed;
    private Method handle, send;
    private Field connection;

    private NmsFakeEntries(Logger log) throws ReflectiveOperationException {
        this.log = log;
        Class<?> update = Class.forName(P + "ClientboundPlayerInfoUpdatePacket");
        Class<?> entryClass = Class.forName(P + "ClientboundPlayerInfoUpdatePacket$Entry");
        actionClass = Class.forName(P + "ClientboundPlayerInfoUpdatePacket$Action");
        packet = update.getDeclaredConstructor(EnumSet.class, List.class);
        packet.setAccessible(true);
        Constructor<?> best = null;
        for (Constructor<?> candidate : entryClass.getDeclaredConstructors())
            if (best == null || candidate.getParameterCount() > best.getParameterCount()) best = candidate;
        if (best == null || best.getParameterCount() < 6) throw new NoSuchMethodException("no player info entry constructor");
        entry = best;
        entry.setAccessible(true);
        remove = Class.forName(P + "ClientboundPlayerInfoRemovePacket").getConstructor(List.class);
        profile = Class.forName("com.mojang.authlib.GameProfile").getConstructor(UUID.class, String.class);
        Class<?> adventure = Class.forName("io.papermc.paper.adventure.PaperAdventure");
        vanilla = adventure.getMethod("asVanilla", Class.forName("net.kyori.adventure.text.Component"));
        Class<?> gameType = Class.forName("net.minecraft.world.level.GameType");
        survival = gameType.getField("SURVIVAL").get(null);
        boolean hasOrder = false;
        for (Object constant : actionClass.getEnumConstants()) if (constant.toString().equals("UPDATE_LIST_ORDER")) hasOrder = true;
        ordered = hasOrder;
    }

    /** The reflection-based implementation, or null when this server's internals are not the expected ones. Internal, not API. */
    public static NmsFakeEntries create(Logger log) {
        try { return new NmsFakeEntries(log); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
            log.log(Level.FINE, "Fake tab entries unavailable: " + unsupported);
            return null;
        }
    }

    @Override public boolean available() { return !failed; }
    @Override public boolean ordered() { return ordered; }

    @Override public boolean add(Player viewer, Collection<TabDiff.Fake> fakes) {
        return send(viewer, fakes, "ADD_PLAYER", "UPDATE_LISTED", "UPDATE_LATENCY", "UPDATE_DISPLAY_NAME", "UPDATE_GAME_MODE", "UPDATE_LIST_ORDER");
    }

    @Override public boolean update(Player viewer, Collection<TabDiff.Fake> fakes) {
        return send(viewer, fakes, "UPDATE_LATENCY", "UPDATE_DISPLAY_NAME", "UPDATE_LIST_ORDER");
    }

    @Override public boolean remove(Player viewer, Collection<UUID> ids) {
        if (ids.isEmpty()) return true;
        try { return deliver(viewer, remove.newInstance(new ArrayList<>(ids))); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError broken) { return fail(broken); }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private boolean send(Player viewer, Collection<TabDiff.Fake> fakes, String... names) {
        if (fakes.isEmpty()) return true;
        try {
            EnumSet actions = EnumSet.noneOf((Class) actionClass);
            for (Object constant : actionClass.getEnumConstants()) for (String name : names) if (constant.toString().equals(name)) actions.add(constant);
            List<Object> entries = new ArrayList<>();
            for (TabDiff.Fake fake : fakes) entries.add(entry(fake));
            return deliver(viewer, packet.newInstance(actions, entries));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError broken) {
            return fail(broken);
        }
    }

    /** Builds an entry by parameter type: UUID, profile, listed, latency, game mode, name, then whatever newer versions added. */
    private Object entry(TabDiff.Fake fake) throws ReflectiveOperationException {
        Class<?>[] types = entry.getParameterTypes();
        Object[] args = new Object[types.length];
        int booleans = 0, ints = 0;
        for (int i = 0; i < types.length; i++) {
            Class<?> type = types[i];
            if (type == UUID.class) args[i] = fake.id();
            else if (type == profile.getDeclaringClass()) args[i] = profile.newInstance(fake.id(), fake.sortName());
            else if (type == boolean.class) args[i] = booleans++ == 0;                       // listed = true, hat = false
            else if (type == int.class) args[i] = ints++ == 0 ? fake.ping() : fake.order();   // latency, list order
            else if (type == survival.getClass() || type.isInstance(survival)) args[i] = survival;
            else if (type.getName().equals("net.minecraft.network.chat.Component")) args[i] = vanilla.invoke(null, fake.display());
            else args[i] = null;                                                            // the chat session
        }
        return entry.newInstance(args);
    }

    private boolean deliver(Player viewer, Object packetObject) throws ReflectiveOperationException {
        if (handle == null) {
            handle = viewer.getClass().getMethod("getHandle");
            Class<?> serverPlayer = handle.getReturnType();
            connection = serverPlayer.getField("connection");
            for (Method method : connection.getType().getMethods())
                if (method.getName().equals("send") && method.getParameterCount() == 1 && method.getParameterTypes()[0].getName().equals("net.minecraft.network.protocol.Packet")) send = method;
            if (send == null) throw new NoSuchMethodException("send(Packet)");
        }
        Object listener = connection.get(handle.invoke(viewer));
        if (listener == null) return false;   // the player is still joining
        send.invoke(listener, packetObject);
        return true;
    }

    private boolean fail(Throwable broken) {
        if (!failed) log.log(Level.WARNING, "Fake tab entries stopped (the server's packets differ from what was expected): " + broken);
        failed = true;
        return false;
    }
}
