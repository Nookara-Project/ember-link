package net.ikelene.bonfire.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The Ember channels this server draws (ember-server PROTOCOL.md 18). Each is set to one thing: join info, synced chat or the
 * console. {@link Views} makes what they look like, this sends it, and does what people press.
 */
final class Channels {
    private static final int POSTS = 36; // per 10 s: Ember takes 40
    private static final int WAITING = 200;
    private static final long STALE_MS = 120_000;
    private static final int OUTPUT_LINES = 100;

    private static final class Channel {
        final String cid;
        volatile String name;
        volatile ChannelState state;
        JsonObject drawn;

        Channel(JsonObject d) {
            cid = BonfireCore.str(d, "cid");
            name = BonfireCore.str(d, "name");
            state = ChannelState.from(obj(d, "state"));
        }
    }

    /** Something that happened in the game, for every chat channel that wants it. */
    static final class Post {
        String event; // one of ChannelState.EVENTS, null: someone wrote something
        String icon;
        String tone;
        String name;
        String avatar;
        String text;
        String server;
        final long at = System.currentTimeMillis();
    }

    private final BonfireCore core;
    private final Map<String, Channel> channels = new ConcurrentHashMap<>();
    private final ArrayDeque<Post> waiting = new ArrayDeque<>(); // while there is no connection
    private final ArrayDeque<Long> sent = new ArrayDeque<>();
    private int skipped;

    Channels(BonfireCore core) {
        this.core = core;
    }

    // ---- which channels

    void ready(JsonObject d) {
        channels.clear();
        JsonElement list = d.get("channels");
        if (list != null && list.isJsonArray()) for (JsonElement e : list.getAsJsonArray()) {
            Channel c = new Channel(e.getAsJsonObject());
            channels.put(c.cid, c);
        }
        changed();
        drawAll();
        List<Post> old;
        synchronized (this) {
            old = new ArrayList<>(waiting);
            waiting.clear();
        }
        long now = System.currentTimeMillis();
        for (Post p : old) if (now - p.at < STALE_MS) post(p);
    }

    void attached(JsonObject d) {
        Channel c = new Channel(d);
        channels.put(c.cid, c);
        changed();
        draw(c);
    }

    void updated(JsonObject d) {
        Channel c = channels.get(String.valueOf(BonfireCore.str(d, "cid")));
        if (c != null && BonfireCore.str(d, "name") != null) c.name = BonfireCore.str(d, "name");
    }

    void detached(JsonObject d) {
        channels.remove(String.valueOf(BonfireCore.str(d, "channel")));
        changed();
    }

    void clear() {
        channels.clear();
        changed();
    }

    boolean any(String purpose) {
        for (Channel c : channels.values()) if (c.state.is(purpose)) return true;
        return false;
    }

    private void changed() {
        core.consoleWanted(any(ChannelState.CONSOLE));
    }

    // ---- drawing

    void drawAll() {
        for (Channel c : channels.values()) draw(c);
    }

    private void draw(Channel c) {
        JsonObject view = Views.of(c.state, core.facts());
        synchronized (c) {
            if (view.equals(c.drawn)) return;
            c.drawn = view;
        }
        JsonObject d = new JsonObject();
        d.addProperty("channel", c.cid);
        d.add("view", view);
        core.sendFrame("view.set", d);
    }

    // ---- someone pressed something

    void action(JsonObject d) {
        JsonObject answer = new JsonObject();
        answer.add("req", d.get("req"));
        Runnable after = null;
        try {
            Channel c = channels.get(String.valueOf(BonfireCore.str(d, "channel")));
            if (c != null) after = act(c, d, answer);
        } catch (RuntimeException e) {
            core.log().error("[Ember Link] Could not do what someone pressed in Ember", e);
            answer.addProperty("ok", false);
            answer.addProperty("toast", "Something went wrong on the Minecraft server.");
        }
        core.sendFrame("action.result", answer);
        if (after != null) after.run();
    }

    private Runnable act(Channel c, JsonObject d, JsonObject answer) {
        JsonObject user = obj(d, "user");
        JsonObject values = obj(d, "values");
        String id = String.valueOf(BonfireCore.str(d, "id"));
        String value = BonfireCore.str(d, "value");
        // (Ember only shows managers these buttons. Checked again, because one of them is a console)
        if (!user.has("manager") || !user.get("manager").getAsBoolean()) return fail(answer, "Only people who can manage the server can do that.");
        switch (id) {
            case "$settings":
                answer.add("view", c.state.purpose == null ? Views.choose(core.facts(), true) : Views.settings(c.state.purpose, c.state, core.facts()));
                return null;
            case "choose":
                answer.add("view", Views.choose(core.facts(), true));
                return null;
            case "purpose":
                answer.add("view", Views.settings(value, c.state, core.facts()));
                return null;
            case "save":
                c.state = c.state.with(value, values);
                answer.add("view", com.google.gson.JsonNull.INSTANCE);
                answer.addProperty("toast", "Saved");
                return () -> {
                    JsonObject s = new JsonObject();
                    s.addProperty("channel", c.cid);
                    s.add("state", c.state.json());
                    core.sendFrame("channel.state", s);
                    draw(c);
                    changed();
                };
            case "run": {
                String line = String.valueOf(BonfireCore.str(values, "line")).trim();
                String cmd = line.startsWith("/") ? line.substring(1).trim() : line;
                if (cmd.isEmpty()) return fail(answer, "Type a command first.");
                if (!core.config().consoleExecEnabled()) return fail(answer, "Running commands is turned off in Ember Link's config.");
                answer.addProperty("reset", true);
                return () -> run(cmd, "run." + BonfireCore.str(d, "req"), user);
            }
            default:
                return fail(answer, "That button doesn't do anything anymore.");
        }
    }

    private static Runnable fail(JsonObject answer, String why) {
        answer.addProperty("ok", false);
        answer.addProperty("toast", why);
        return null;
    }

    // ---- the console

    private void run(String cmd, String key, JsonObject user) {
        String name = BonfireCore.str(user, "username");
        core.log().info("[Ember Link] " + name + " ran: " + BonfireCore.hideLinkCode(cmd));
        Ui by = Ui.obj().set("name", name).set("avatar", BonfireCore.str(user, "avatar"));
        log(List.of(command(cmd, key, by, null, null)));
        CompletableFuture<CommandResult> f;
        try {
            f = core.platform().runConsoleCommand(cmd);
        } catch (Throwable t) {
            f = CompletableFuture.completedFuture(CommandResult.fail("error", List.of(String.valueOf(t))));
        }
        f.orTimeout(10, TimeUnit.SECONDS).whenComplete((r, ex) -> {
            Throwable why = ex == null ? null : ex.getCause() != null ? ex.getCause() : ex;
            boolean late = why instanceof TimeoutException;
            boolean ok = why == null && r.ok;
            List<Ui> lines = new ArrayList<>();
            lines.add(command(cmd, key, by, ok ? "DONE" : late ? "NO ANSWER" : "FAILED", ok ? "success" : late ? "warning" : "danger"));
            List<String> out = why == null ? r.output : late ? List.of("No answer after 10 seconds. It may still have run.") : List.of(String.valueOf(why));
            for (String s : outputLines(out)) lines.add(Ui.obj().set("text", s).set("tone", ok ? "muted" : "danger"));
            log(lines);
        });
    }

    private static Ui command(String cmd, String key, Ui by, String label, String tone) {
        Segment s = new Segment("> " + BonfireCore.hideLinkCode(cmd));
        s.b = true;
        return Ui.obj().set("key", key).set("by", by).set("label", label).set("tone", tone == null ? "accent" : tone).set("text", List.of(s));
    }

    private List<String> outputLines(List<String> output) {
        List<String> out = new ArrayList<>();
        for (String raw : output) {
            for (String line : (raw == null ? "" : raw).split("\n", -1)) {
                if (out.size() == OUTPUT_LINES) {
                    out.add("... (there was more)");
                    return out;
                }
                String clean = Text.cleanLogLine(line);
                if (core.config().redactIps()) clean = Text.redactIps(clean);
                if (!clean.isBlank()) out.add(Text.clamp(clean, 2000));
            }
        }
        return out;
    }

    /** A command someone typed in the server's own console, or over RCON. */
    void localCommand(String source, String by, String cmd) {
        String who = source.equals("rcon") ? "RCON" : "CONSOLE";
        JsonObject d = new JsonObject();
        d.addProperty("text", "[" + who + "] " + Text.clamp(cmd, 900));
        core.sendFrame("audit", d);
        if (any(ChannelState.CONSOLE)) log(List.of(command(cmd, null, Ui.obj().set("name", by == null || by.isBlank() ? who : Text.clamp(by, 40)), null, null)));
    }

    void log(List<Ui> lines) {
        JsonArray a = new JsonArray();
        for (Ui l : lines) a.add(l.json());
        JsonObject d = new JsonObject();
        d.addProperty("id", "console");
        d.add("lines", a);
        core.sendFrame("log.append", d);
    }

    // ---- the game -> Ember

    void post(Post p) {
        if (!core.gatewayReady()) {
            synchronized (this) {
                if (waiting.size() >= WAITING) waiting.removeFirst();
                waiting.addLast(p);
            }
            return;
        }
        for (Channel c : channels.values()) {
            ChannelState s = c.state;
            if (!s.is(ChannelState.CHAT) || (p.event != null && !s.shows(p.event))) continue;
            int missed = take();
            if (missed < 0) continue;
            if (missed > 0) send(c, skippedNote(missed));
            send(c, p);
        }
    }

    /** How many were left out since the last one that went through, or -1: this one is too. */
    private synchronized int take() {
        long now = System.currentTimeMillis();
        while (!sent.isEmpty() && now - sent.peekFirst() > 10_000) sent.removeFirst();
        if (sent.size() >= POSTS) {
            skipped++;
            return -1;
        }
        sent.addLast(now);
        int n = skipped;
        skipped = 0;
        return n;
    }

    private Post skippedNote(int n) {
        Post p = new Post();
        p.event = "server";
        p.icon = "alert-triangle";
        p.tone = "warning";
        p.name = core.serverName();
        p.text = n == 1 ? "A message was skipped (too many at once)" : n + " messages were skipped (too many at once)";
        return p;
    }

    private void send(Channel c, Post p) {
        core.sendFrame("message.send", message(c.cid, p, c.state.showServerTag));
    }

    static JsonObject message(String cid, Post p, boolean serverTag) {
        Ui author = Ui.obj().set("name", p.name).set("avatar", p.avatar);
        if (serverTag && p.server != null && !p.server.isBlank()) author.set("badges", List.of(Ui.badge(p.server, "neutral", null)));
        return Ui.obj().set("channel", cid).set("author", author).set("text", p.text)
                .set("style", p.event == null ? null : "event").set("icon", p.icon).set("tone", p.tone).json();
    }

    // ---- Ember -> the game

    /** The message as the game shows it, null when this channel isn't a chat. */
    BonfireChat toGame(JsonObject d) {
        Channel c = channels.get(String.valueOf(BonfireCore.str(d, "channel")));
        if (c == null || !c.state.is(ChannelState.CHAT)) return null;
        BonfireChat m = BonfireCore.GSON.fromJson(d, BonfireChat.class);
        m.channel = c.name;
        String shown = BonfireCore.str(obj(d, "author"), "display_name");
        if (m.author != null && shown != null && !shown.isBlank()) m.author.username = shown;
        return m;
    }

    private static JsonObject obj(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }
}
