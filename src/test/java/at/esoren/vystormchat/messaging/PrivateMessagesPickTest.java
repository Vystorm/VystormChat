package at.esoren.vystormchat.messaging;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** /vchat msg name lookup: hidden (vanished) players never shadow or receive. Runs on any thread with isolated fixtures. */
class PrivateMessagesPickTest {
    private static Player player(String name, boolean visible) {
        Player p = mock(Player.class);
        when(p.getName()).thenReturn(name);
        when(p.isOp()).thenReturn(visible); // marker for the visibility predicate below
        return p;
    }

    @Test void givenHiddenPlayerWithCloserName_whenPicked_thenVisibleOneFound() {
        Player hidden = player("Steve", false);
        Player visible = player("Steve2", true);
        assertSame(visible, PrivateMessages.pick(List.of(hidden, visible), "Ste", Player::isOp));
        assertNull(PrivateMessages.pick(List.of(visible, hidden), "steve", Player::isOp),
                "the exact name of a hidden player finds nobody, not the similar visible name");
        assertNull(PrivateMessages.pick(List.of(hidden), "Steve", Player::isOp), "a hidden player is never found");
    }

    @Test void givenExactAndLongerNames_whenPicked_thenExactWinsElseShortest() {
        Player alex = player("Alex", true), alexander = player("Alexander", true), al = player("Al", true);
        assertSame(alex, PrivateMessages.pick(List.of(alexander, alex), "alex", Player::isOp));
        assertSame(alex, PrivateMessages.pick(List.of(alexander, alex), "Ale", Player::isOp));
        assertSame(al, PrivateMessages.pick(List.of(alexander, alex, al), "al", Player::isOp));
        assertNull(PrivateMessages.pick(List.of(alex), "", Player::isOp));
        assertNull(PrivateMessages.pick(List.of(alex), "Bob", Player::isOp));
    }
}
