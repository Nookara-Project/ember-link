package net.ikelene.bonfire.core;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** What a Minecraft server's channels look like in Ember. Only builds them: {@link Channels} sends them and hears the buttons. */
final class Views {
    private Views() {
    }

    /** The server as it is now. */
    static final class Facts {
        Mode mode = Mode.STANDALONE;
        String platform = "";
        String version = "";
        String address = "";
        long startedAt;
        boolean chat = true;
        boolean events = true;
        boolean console = true;
        boolean exec = true;
        StatusSnapshot status = new StatusSnapshot();
    }

    static JsonObject of(ChannelState s, Facts f) {
        if (s.is(ChannelState.INFO)) return info(s, f);
        if (s.is(ChannelState.CHAT)) return chat(s, f);
        if (s.is(ChannelState.CONSOLE)) return console(f);
        return choose(f, false);
    }

    // ---- join info

    private static JsonObject info(ChannelState s, Facts f) {
        StatusSnapshot st = f.status;
        String address = addressOf(s, f);
        boolean motd = st.motd != null && !Segments.plain(st.motd).isBlank();
        Ui card = Ui.part("card").set("title", motd ? st.motd : "Minecraft server").set("image", "plugin:icon").set("pixelated", true).set("icon", "pickaxe")
                .set("badges", List.of(Ui.badge(label(f.platform), "neutral", null)));
        card.add(address.isEmpty()
                ? Ui.muted("No address yet. Set it with the gear above.").set("only", "managers")
                : Ui.part("code").set("text", address));
        List<Ui> fields = new ArrayList<>();
        String version = st.version == null || st.version.isBlank() ? f.version : st.version;
        if (!version.isBlank()) fields.add(field("Version", version, "tag"));
        if (st.tps != null) fields.add(field("TPS", String.format(Locale.ROOT, "%.1f", st.tps), "zap"));
        if (!fields.isEmpty()) card.add(Ui.part("fields").set("items", fields));
        card.add(Ui.part("progress").set("label", "Players").set("value", st.players.online).set("max", Math.max(1, st.players.max)).set("tone", "success"));
        card.add(Ui.part("time").set("at", f.startedAt).set("style", "duration").set("label", "Up for").set("icon", "clock"));
        Ui page = Ui.page(false).set("settings", true).add(card);
        if (s.showPlayers && st.players.list != null && !st.players.list.isEmpty()) players(page, st);
        if (st.backends != null && !st.backends.isEmpty()) {
            List<Ui> items = new ArrayList<>();
            for (StatusSnapshot.Backend b : st.backends.subList(0, Math.min(100, st.backends.size()))) {
                String text = b.players == null ? b.version : b.players.online + " / " + b.players.max + (b.version == null || b.version.isBlank() ? "" : "  ·  " + b.version);
                items.add(Ui.obj().set("title", b.name).set("text", text).set("icon", "server")
                        .set("badges", List.of(b.online ? Ui.badge("Online", "success", null) : Ui.badge("Offline", "neutral", null))));
            }
            page.add(Ui.heading("Servers", 3), Ui.part("list").set("items", items));
        }
        return page.json();
    }

    private static void players(Ui page, StatusSnapshot st) {
        Map<String, List<Ui>> groups = new LinkedHashMap<>();
        for (StatusSnapshot.PlayerEntry p : st.players.list) {
            String where = st.backends == null || p.server == null ? "" : p.server;
            groups.computeIfAbsent(where, k -> new ArrayList<>())
                    .add(Ui.obj().set("title", p.display == null || p.display.isBlank() ? p.name : p.display).set("image", head(p.uuid, p.name, false, 32)).set("pixelated", true));
        }
        int n = 0;
        for (Map.Entry<String, List<Ui>> g : groups.entrySet()) {
            if (n++ == 30) break;
            page.add(Ui.heading(g.getKey().isEmpty() ? "Online now" : g.getKey(), 3), Ui.part("list").set("layout", "grid").set("items", g.getValue()));
        }
    }

    // ---- synced chat

    private static JsonObject chat(ChannelState s, Facts f) {
        StatusSnapshot st = f.status;
        String address = addressOf(s, f);
        Ui row = Ui.part("row").set("justify", "between").set("align", "center")
                .add(Ui.part("badge").set("text", st.players.online + " / " + st.players.max + " playing").set("tone", st.players.online > 0 ? "success" : "neutral").set("icon", "users"));
        if (!address.isEmpty()) row.add(Ui.part("button").set("label", address).set("copy", address).set("icon", "copy").set("style", "link"));
        Ui v = Ui.chat().set("settings", true).set("placeholder", "Say something to the people in the game").add(row);
        if (!f.chat) v.set("readonly", true).set("notice", Ui.obj().set("tone", "warning").set("text", "Chat is turned off in Ember Link's config.properties on the server."));
        return v.json();
    }

    // ---- console

    private static JsonObject console(Facts f) {
        Ui page = Ui.page(true).set("settings", true);
        if (!f.console) return page.add(Ui.notice("warning", "The console is turned off in Ember Link's config.properties on the server.")).json();
        page.add(Ui.part("log").set("id", "console").set("tall", true).set("empty", "No lines yet. New ones show up here by themselves."));
        if (!f.exec) return page.add(Ui.muted("Running commands from Ember is turned off in Ember Link's config.properties.")).json();
        return page.add(Ui.part("form").set("id", "command").add(Ui.part("row").set("align", "end").add(
                Ui.part("input").set("id", "line").set("placeholder", "Type a command (no / needed)").set("max_length", 1000).set("required", true).set("history", true),
                Ui.button("run", "Run", "send", "primary")))).json();
    }

    // ---- setting it up: first what the channel is for, then the settings of that

    static JsonObject choose(Facts f, boolean personal) {
        List<Ui> items = new ArrayList<>();
        items.add(Ui.obj().set("value", ChannelState.INFO).set("title", "Join info").set("text", "The address, who is playing and how the server is doing").set("icon", "server"));
        if (f.mode != Mode.PROXIED) items.add(Ui.obj().set("value", ChannelState.CHAT).set("title", "Synced chat").set("text", "Chat that goes both ways, with joins, deaths and advancements").set("icon", "message-circle"));
        if (f.console) items.add(Ui.obj().set("value", ChannelState.CONSOLE).set("title", "Console").set("text", "The server's log, and running commands. Only people who can manage the server see it").set("icon", "terminal"));
        Ui page = Ui.page(true).set("title", personal ? "Settings" : null)
                .add(Ui.heading("What is this channel for?", 1), Ui.part("list").set("id", "purpose").set("items", items));
        if (f.mode == Mode.PROXIED) page.add(Ui.muted("This server is behind a proxy. For synced chat, pick the proxy."));
        return page.json();
    }

    static JsonObject settings(String purpose, ChannelState s, Facts f) {
        Ui form = Ui.part("form").set("id", "settings");
        String title = "Join info";
        if (ChannelState.CONSOLE.equals(purpose)) {
            title = "Console";
            form.add(Ui.notice("warning", "Everyone who can manage this Ember server can run any command here. Each one is logged with who ran it."));
        } else {
            form.add(Ui.part("input").set("id", "address").set("label", "Address").set("value", s.address).set("max_length", 120)
                    .set("placeholder", f.address.isEmpty() ? "play.example.net" : f.address).set("hint", "Where players connect. Empty: the public-address in Ember Link's config."));
            if (ChannelState.INFO.equals(purpose)) {
                form.add(Ui.toggle("show_players", "Show who is playing", "Heads and names", s.showPlayers));
            } else {
                title = "Synced chat";
                form.add(Ui.heading("Also show", 3));
                for (Map.Entry<String, String> e : ChannelState.EVENTS.entrySet()) {
                    if (e.getKey().equals("switch") && f.mode != Mode.PROXY) continue;
                    form.add(Ui.toggle("events." + e.getKey(), e.getValue(), null, s.shows(e.getKey())));
                }
                if (f.mode == Mode.PROXY) form.add(Ui.toggle("show_server_tag", "Show which server", "A badge next to the name, like survival", s.showServerTag));
                if (!f.events) form.add(Ui.muted("These are all off right now: events.enabled=false in Ember Link's config."));
            }
        }
        form.add(Ui.part("row").add(
                Ui.button("save", "Save", "check", "primary").set("value", purpose),
                Ui.button("choose", "Use it for something else", null, "secondary").set("submit", false)));
        return Ui.page(true).set("title", "Settings").add(Ui.heading(title, 1), form).json();
    }

    // ---- shared

    static String addressOf(ChannelState s, Facts f) {
        return s.address.isBlank() ? f.address : s.address;
    }

    private static Ui field(String label, String value, String icon) {
        return Ui.obj().set("label", label).set("value", value).set("icon", icon);
    }

    static String label(String platform) {
        return platform.isEmpty() ? "Minecraft" : Character.toUpperCase(platform.charAt(0)) + platform.substring(1);
    }

    /** A player's head. Ones without a Mojang account (offline mode, Bedrock) go by name. */
    static String head(String uuid, String name, boolean bedrock, int size) {
        UUID id = null;
        try {
            id = uuid == null ? null : UUID.fromString(uuid);
        } catch (IllegalArgumentException ignored) {
        }
        String n = name == null ? "" : name.startsWith(".") ? name.substring(1) : name;
        boolean byName = bedrock || id == null || id.version() == 3 || id.getMostSignificantBits() == 0;
        String who = byName ? (n.matches("[A-Za-z0-9_ ]{1,32}") ? n.replace(' ', '_') : "MHF_Steve") : id.toString();
        return "https://mc-heads.net/avatar/" + who + "/" + size;
    }
}
