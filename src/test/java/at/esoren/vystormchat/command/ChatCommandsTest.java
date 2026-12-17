package at.esoren.vystormchat.command;

import at.esoren.vystormchat.ChatPlugin;
import at.esoren.vystormchat.Settings;
import at.esoren.vystormchat.chat.Channel;
import at.esoren.vystormchat.chat.ChatService;
import at.esoren.vystormchat.messaging.PrivateMessages;
import at.esoren.vystormchat.moderation.storage.MuteStore;
import at.esoren.vystormchat.profile.Profile;
import at.esoren.vystormchat.profile.storage.ProfileStore;
import at.esoren.vystormchat.ui.ChatMenu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.commands.CommandRegistration;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.commands.CommandTesting;
import Vystorm.vystorm_core.lang.Lang;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** The chat commands as Core command trees with the real language files. Runs on any thread with isolated fixtures. */
class ChatCommandsTest {
    private final List<String> chat = new ArrayList<>();

    private static String read(String name) throws Exception {
        try (InputStream in = ChatCommandsTest.class.getResourceAsStream("/lang/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private Map<String, CommandRegistration> trees() throws Exception {
        Plugin plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getName()).thenReturn("VystormChat");
        Lang lang = Lang.create("VystormChat", Map.of("en", read("en.yml"), "de", read("de.yml"), "zh_cn", read("zh_cn.yml")));
        Map<String, CommandRegistration> out = new LinkedHashMap<>();
        for (CommandSpec spec : Commands.specs(null)) out.put(spec.name(), CommandTesting.detached(plugin, lang, spec));
        return out;
    }

    private Player player(Locale locale, String... permissions) {
        Player p = mock(Player.class);
        when(p.locale()).thenReturn(locale);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.hasPermission(anyString())).thenAnswer(i -> List.of(permissions).contains((String) i.getArgument(0)));
        doAnswer(i -> { chat.add(PlainTextComponentSerializer.plainText().serialize((Component) i.getArgument(0))); return null; })
                .when(p).sendMessage(any(Component.class));
        return p;
    }

    @Test
    void givenFreeNames_whenListed_thenMessageShortcutsAndSeparateIgnoreCommandsExist() throws Exception {
        var trees = trees();
        assertEquals(List.of("vchat", "channel", "msg", "reply", "ignore", "unignore", "socialspy", "mute", "unmute", "clearchat", "slowmode", "discord"), List.copyOf(trees.keySet()));
        assertEquals(List.of("tell", "w", "whisper", "m", "pm", "dm"), trees.get("msg").fixedAliases());
        for (CommandRegistration r : trees.values()) assertEquals(List.of(), r.conflicts(), r.label());
    }

    @Test
    void givenChannelCommand_whenCompleting_thenLocalizedSubcommands() throws Exception {
        CommandRegistration channel = trees().get("channel");
        // channel names come from the plugin (null here), so only the subcommands are offered without a running plugin
        assertTrue(channel.suggest(player(Locale.GERMANY, "vystormchat.use"), "kanal", new String[]{"l"}).contains("liste"));
        assertTrue(channel.suggest(player(Locale.SIMPLIFIED_CHINESE, "vystormchat.use"), "频道", new String[]{"列"}).contains("列表"));
        assertTrue(channel.suggest(player(Locale.US, "vystormchat.use"), "channel", new String[]{"le"}).contains("leave"));
    }

    @Test
    void givenVchat_whenCompletingWithPermissions_thenOnlyAllowedLocalizedSubs() throws Exception {
        CommandRegistration vchat = trees().get("vchat");
        assertEquals(List.of("menü", "inventory", "report", "emojis", "hilfe"), vchat.suggest(player(Locale.GERMANY, "vystormchat.use"), "vchat", new String[]{""}));
        assertEquals(List.of("menu", "inventory", "report", "reports", "mutes", "moderation", "emojis", "discord", "reload", "help"),
                vchat.suggest(player(Locale.US, "vystormchat.use", "vystormchat.mute", "vystormchat.moderate", "vystormchat.admin"), "vchat", new String[]{""}));
    }

    @Test
    void givenHelp_whenGerman_thenLocalizedUsage() throws Exception {
        trees().get("msg").execute(player(Locale.GERMANY, "vystormchat.msg"), "nachricht", new String[0]);
        String all = String.join("\n", chat);
        assertTrue(all.contains("Es fehlt: SPIELER"), all);
        assertTrue(all.contains("Verwendung: /nachricht SPIELER NACHRICHT..."), all);
        chat.clear();
        trees().get("channel").execute(player(Locale.GERMANY, "vystormchat.use"), "kanal", new String[]{"hilfe"});
        assertTrue(String.join("\n", chat).contains("/kanal verlassen KANAL – Einen Kanal ausblenden"), chat.toString());
    }

    @Test
    void givenMissingPermission_whenRun_thenRefusedInPlayersLanguage() throws Exception {
        trees().get("mute").execute(player(Locale.GERMANY, "vystormchat.use"), "mute", new String[]{"Bob"});
        assertEquals("Dafür hast du keine Berechtigung.", chat.get(0));
    }

    @Test
    void occupiedMessageAliasesAreNotClaimedByCoreSpecs() {
        var map = mock(org.bukkit.command.CommandMap.class);
        var existing = mock(org.bukkit.command.Command.class);
        for (String alias : List.of("m", "dm", "tell", "w")) when(map.getCommand(alias)).thenReturn(existing);
        var msg = Commands.specs(null, alias -> map.getCommand(alias) != null).stream()
                .filter(spec -> spec.name().equals("msg")).findFirst().orElseThrow();
        assertEquals(List.of("whisper", "pm"), msg.aliases());
        assertTrue(Commands.specs(null, alias -> true).stream()
                .noneMatch(spec -> spec.name().equals("msg")));
        verify(map, never()).register(anyString(), any(org.bukkit.command.Command.class));
    }

    @Test
    void commandActionsUseExplicitStatesAndRequireClearConfirmation() throws Exception {
        ChatPlugin plugin = mock(ChatPlugin.class);
        PrivateMessages messages = mock(PrivateMessages.class);
        ChatMenu menu = mock(ChatMenu.class);
        when(plugin.menu()).thenReturn(menu);
        when(plugin.messages()).thenReturn(messages);
        Plugin owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getName()).thenReturn("VystormChat");
        Lang lang = Lang.create("VystormChat", Map.of("en", read("en.yml")));
        Map<String, CommandRegistration> roots = new LinkedHashMap<>();
        for (var spec : Commands.specs(plugin, "msg"::equals))
            roots.put(spec.name(), CommandTesting.detached(owner, lang, spec));
        assertFalse(roots.containsKey("msg"));
        Player actor = player(Locale.US, "vystormchat.use", "vystormchat.msg", "vystormchat.ignore", "vystormchat.clearchat");
        roots.get("vchat").execute(actor, "vchat", new String[]{"msg", "Alex", "hello"});
        roots.get("tell").execute(actor, "tell", new String[]{"Alex", "hello"});
        verify(messages, times(2)).send(actor, "Alex", "hello");
        for (String root : List.of("ignore", "unignore"))
            roots.get(root).execute(actor, root, new String[]{"Alex"});
        verify(plugin).ignoreCommand(actor, "Alex", true);
        verify(plugin).ignoreCommand(actor, "Alex", false);
        var clear = roots.get("clearchat");
        clear.execute(actor, "cc", new String[0]);
        clear.execute(actor, "cc", new String[]{"confirm"});
        verify(menu, times(2)).confirmClear(eq(actor), any());
        verify(plugin, never()).clearChat(any());
        var console = mock(org.bukkit.command.ConsoleCommandSender.class);
        when(console.hasPermission(anyString())).thenReturn(true);
        clear.execute(console, "cc", new String[0]);
        verify(plugin, never()).clearChat(any());
        assertTrue(clear.suggest(console, "cc", new String[]{"con"}).contains("confirm"));
        clear.execute(console, "clearchat", new String[]{"confirm"});
        verify(plugin).clearChat(console);
    }

    @Test
    void channelAndUnmuteCompletionFollowMembershipAndActiveMuteRecords() throws Exception {
        ChatPlugin plugin = mock(ChatPlugin.class, RETURNS_DEEP_STUBS);
        Plugin owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getName()).thenReturn("VystormChat");
        Lang lang = Lang.create("VystormChat", Map.of("en", read("en.yml")));
        var config = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                new java.io.File("src/main/resources/config.yml"));
        Settings settings = new Settings(config, java.util.logging.Logger.getLogger("test"));
        when(plugin.service().settings()).thenReturn(settings);
        Player actor = player(Locale.US, "vystormchat.use", "vystormchat.mute");
        UUID actorId = actor.getUniqueId();
        when(plugin.profiles().get(actorId)).thenReturn(new Profile(actorId));
        when(plugin.mutes().list(anyLong())).thenReturn(List.of(new MuteStore.Mute(UUID.randomUUID(), "OfflineAlex", 0, 0, "", "owner")));
        Map<String, CommandRegistration> roots = new LinkedHashMap<>();
        for (var spec : Commands.specs(plugin, alias -> false))
            roots.put(spec.name(), CommandTesting.detached(owner, lang, spec));
        var channel = roots.get("channel");
        var join = channel.suggest(actor, "channel", new String[]{"join", ""});
        var leave = channel.suggest(actor, "channel", new String[]{"leave", ""});
        assertTrue(join.contains("world") && !join.contains("global") && !join.contains("party"), join.toString());
        assertTrue(leave.contains("global") && !leave.contains("world") && !leave.contains("party"), leave.toString());
        assertEquals(List.of("OfflineAlex"), roots.get("unmute").suggest(actor, "unmute", new String[]{"Off"}));
    }

    @Test
    void channelAliasesWorkForJoinLeaveAndSlowModeLikeForSwitching() throws Exception {
        ChatPlugin plugin = mock(ChatPlugin.class, RETURNS_DEEP_STUBS);
        Plugin owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getName()).thenReturn("VystormChat");
        Lang lang = Lang.create("VystormChat", Map.of("en", read("en.yml")));
        var config = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                new java.io.File("src/main/resources/config.yml"));
        Settings settings = new Settings(config, java.util.logging.Logger.getLogger("test"));
        when(plugin.service().settings()).thenReturn(settings);
        Player actor = player(Locale.US, "vystormchat.use", "vystormchat.slowmode");
        Map<String, CommandRegistration> roots = new LinkedHashMap<>();
        for (var spec : Commands.specs(plugin, alias -> false))
            roots.put(spec.name(), CommandTesting.detached(owner, lang, spec));
        Channel global = settings.channel("global"), world = settings.channel("world");
        assertTrue(global.aliases().contains("g") && world.aliases().contains("wc"), "default config aliases");
        // /ch g already switched to Global; join, leave and slowmode now take the same alias (and any case)
        roots.get("channel").execute(actor, "ch", new String[]{"g"});
        verify(plugin).focus(actor, global);
        roots.get("channel").execute(actor, "ch", new String[]{"leave", "g"});
        verify(plugin).listen(actor, global, false);
        roots.get("channel").execute(actor, "ch", new String[]{"join", "WC"});
        verify(plugin).listen(actor, world, true);
        roots.get("slowmode").execute(actor, "slowmode", new String[]{"5", "g"});
        verify(plugin).slowMode(actor, global, 5);
        assertFalse(String.join("\n", chat).contains("There is no channel"), chat.toString());
        // a name that is neither an id nor an alias still answers the unknown-channel message
        roots.get("channel").execute(actor, "ch", new String[]{"leave", "nope"});
        assertTrue(String.join("\n", chat).contains("There is no channel 'nope'"), chat.toString());
        verify(plugin, never()).listen(eq(actor), isNull(), anyBoolean());
    }

    @Test
    void keywordCommandsAreLocalizedPersistentAndPermissionChecked() throws Exception {
        var plugin = mock(ChatPlugin.class);
        var profiles = mock(ProfileStore.class);
        var service = mock(ChatService.class);
        Plugin owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getName()).thenReturn("VystormChat");
        when(plugin.profiles()).thenReturn(profiles);
        when(plugin.service()).thenReturn(service);
        when(service.settings()).thenReturn(new Settings(new org.bukkit.configuration.file.YamlConfiguration(), java.util.logging.Logger.getLogger("test")));
        var lang = Lang.create("VystormChat", Map.of("en", read("en.yml"), "de", read("de.yml"), "zh_cn", read("zh_cn.yml")));
        var command = CommandTesting.detached(owner, lang, Commands.specs(plugin, alias -> false).getFirst());
        Player allowed = player(Locale.GERMANY, "vystormchat.use", "vystormchat.keywords");
        Profile profile = new Profile(allowed.getUniqueId());
        when(profiles.get(allowed.getUniqueId())).thenReturn(profile);
        command.execute(allowed, "vchat", new String[]{"stichworte", "hinzufügen", "iron", "ingot"});
        assertEquals(List.of("iron ingot"), profile.keywords());
        command.execute(allowed, "vchat", new String[]{"stichworte", "pausieren"});
        assertFalse(profile.keywordAlerts());
        profile.takeDirty();
        chat.clear();
        command.execute(allowed, "vchat", new String[]{"stichworte", "testen", "Selling", "IRON", "INGOT"});
        assertTrue(String.join("\n", chat).contains("Vorschau: Treffer für iron ingot"));
        assertFalse(profile.keywordAlerts(), "preview must keep alerts paused");
        assertFalse(profile.takeDirty(), "preview must not write profile data");
        assertEquals(List.of("iron ingot"), profile.keywords());
        chat.clear();
        command.execute(allowed, "vchat", new String[]{"keywords", "test", "diamond"});
        assertTrue(String.join("\n", chat).contains("Vorschau: kein Treffer"));
        command.execute(allowed, "vchat", new String[]{"keywords", "resume"});
        assertTrue(profile.keywordAlerts());
        command.execute(allowed, "vchat", new String[]{"keywords"});
        assertTrue(String.join("\n", chat).contains("iron ingot"));
        command.execute(allowed, "vchat", new String[]{"关键词", "移除", "iron", "ingot"});
        assertTrue(profile.keywords().isEmpty());
        Player denied = player(Locale.US, "vystormchat.use");
        command.execute(denied, "vchat", new String[]{"keywords", "add", "gold"});
        command.execute(denied, "vchat", new String[]{"keywords", "test", "gold"});
        verify(profiles, never()).get(denied.getUniqueId());
        assertFalse(command.suggest(denied, "vchat", new String[]{""}).contains("keywords"));
    }

    @Test
    void replyLockIsLocalizedPermissionCheckedAndDispatched() throws Exception {
        var plugin = mock(ChatPlugin.class);
        var messages = mock(PrivateMessages.class);
        Plugin owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getName()).thenReturn("VystormChat");
        when(plugin.messages()).thenReturn(messages);
        var lang = Lang.create("VystormChat", Map.of("en", read("en.yml"), "de", read("de.yml"), "zh_cn", read("zh_cn.yml")));
        var spec = Commands.specs(plugin, alias -> false).getFirst();
        var command = CommandTesting.detached(owner, lang, spec);
        Player allowed = player(Locale.GERMANY, "vystormchat.use", "vystormchat.msg");
        assertTrue(command.suggest(allowed, "vchat", new String[]{"antwort"}).contains("antwortsperre"));
        command.execute(allowed, "vchat", new String[]{"antwortsperre"});
        verify(messages).toggleReplyLock(allowed);
        Player denied = player(Locale.US, "vystormchat.use");
        command.execute(denied, "vchat", new String[]{"replylock"});
        verify(messages, never()).toggleReplyLock(denied);
        assertFalse(command.suggest(denied, "vchat", new String[]{""}).contains("replylock"));
        Player chinese = player(Locale.SIMPLIFIED_CHINESE, "vystormchat.use", "vystormchat.msg");
        command.execute(chinese, "vchat", new String[]{"锁定回复"});
        verify(messages).toggleReplyLock(chinese);
    }
}
