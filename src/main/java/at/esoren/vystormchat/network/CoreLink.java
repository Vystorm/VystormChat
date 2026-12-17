package at.esoren.vystormchat.network;

import at.esoren.vystormchat.tablist.TabNetwork;
import at.esoren.vystormchat.tablist.TabWire;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.network.Network;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.BiConsumer;

/** Core's network hub behind {@link TabNetwork.Link}; every call is safe without a proxy and on a Core without the network. May be used on any thread. Internal, not API. */
public final class CoreLink implements TabNetwork.Link, ChatNetwork.Link {
    private Network network() {
        try { return CoreApi.has(CoreApi.Capability.NETWORK) ? CoreApi.network() : null; }
        catch (RuntimeException | LinkageError missing) { return null; }
    }

    @Override public boolean connected() {
        Network network = network();
        try { return network != null && network.connected(); } catch (RuntimeException | LinkageError failed) { return false; }
    }

    @Override public String serverName() {
        Network network = network();
        try { return network == null ? "" : network.serverName(); } catch (RuntimeException | LinkageError failed) { return ""; }
    }

    @Override public Collection<String> servers() {
        Network network = network();
        List<String> out = new ArrayList<>();
        try { if (network != null) for (var server : network.servers()) if (server.connected()) out.add(server.name()); }
        catch (RuntimeException | LinkageError failed) { out.clear(); }
        return out;
    }

    @Override public int networkPlayers() {
        Network network = network();
        int sum = 0;
        try { if (network != null) for (var server : network.servers()) if (server.connected()) sum += server.players(); }
        catch (RuntimeException | LinkageError failed) { return 0; }
        return sum;
    }

    @Override public void broadcast(byte[] payload) {
        Network network = network();
        try { if (network != null) network.broadcast(TabWire.CHANNEL, payload); } catch (RuntimeException | LinkageError ignored) { /* dropped like Core drops it */ }
    }

    @Override public AutoCloseable subscribe(BiConsumer<String, byte[]> listener) {
        Network network = network();
        if (network == null) return () -> { };
        try {
            var subscription = network.subscribe(TabWire.CHANNEL, listener::accept);
            return subscription::close;
        } catch (RuntimeException | LinkageError failed) {
            return () -> { };
        }
    }

    @Override public void broadcast(String channel, byte[] payload) {
        Network network = network();
        try { if (network != null) network.broadcast(channel, payload); } catch (RuntimeException | LinkageError ignored) { /* dropped like Core drops it */ }
    }

    @Override public AutoCloseable subscribe(String channel, BiConsumer<String, byte[]> listener) {
        Network network = network();
        if (network == null) return () -> { };
        try {
            var subscription = network.subscribe(channel, listener::accept);
            return subscription::close;
        } catch (RuntimeException | LinkageError failed) {
            return () -> { };
        }
    }
}
