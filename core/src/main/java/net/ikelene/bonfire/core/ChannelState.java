package net.ikelene.bonfire.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.Map;

/** What someone set a channel to. Ember keeps it with the channel (channel.state), so nothing is stored here. */
final class ChannelState {
    static final String INFO = "info";
    static final String CHAT = "chat";
    static final String CONSOLE = "console";
    /** The events a chat can show, with their labels. */
    static final Map<String, String> EVENTS = new LinkedHashMap<>();

    static {
        EVENTS.put("join", "Joins");
        EVENTS.put("leave", "Leaves");
        EVENTS.put("death", "Deaths");
        EVENTS.put("advancement", "Advancements");
        EVENTS.put("switch", "Server switches");
        EVENTS.put("server", "Server start and stop");
    }

    String purpose; // null: not set up yet
    String address = "";
    boolean showPlayers = true;
    boolean showServerTag = true;
    final Map<String, Boolean> events = new LinkedHashMap<>();

    boolean is(String what) {
        return what.equals(purpose);
    }

    boolean shows(String event) {
        return events.getOrDefault(event, true);
    }

    static ChannelState from(JsonObject o) {
        ChannelState s = new ChannelState();
        if (o == null) return s;
        String p = BonfireCore.str(o, "purpose");
        if (INFO.equals(p) || CHAT.equals(p) || CONSOLE.equals(p)) s.purpose = p;
        String a = BonfireCore.str(o, "address");
        s.address = a == null ? "" : a;
        s.showPlayers = flag(o, "show_players", true);
        s.showServerTag = flag(o, "show_server_tag", true);
        JsonElement ev = o.get("events");
        if (ev != null && ev.isJsonObject()) for (String k : EVENTS.keySet()) s.events.put(k, flag(ev.getAsJsonObject(), k, true));
        return s;
    }

    /** The same with what a settings form sent: a value that isn't in it stays as it was. */
    ChannelState with(String newPurpose, JsonObject values) {
        ChannelState s = from(json());
        s.purpose = newPurpose;
        String a = BonfireCore.str(values, "address");
        if (a != null) s.address = a.trim();
        s.showPlayers = flag(values, "show_players", showPlayers);
        s.showServerTag = flag(values, "show_server_tag", showServerTag);
        for (String k : EVENTS.keySet()) s.events.put(k, flag(values, "events." + k, shows(k)));
        return s;
    }

    JsonObject json() {
        JsonObject o = new JsonObject();
        if (purpose != null) o.addProperty("purpose", purpose);
        o.addProperty("address", address);
        o.addProperty("show_players", showPlayers);
        o.addProperty("show_server_tag", showServerTag);
        JsonObject ev = new JsonObject();
        for (String k : EVENTS.keySet()) ev.addProperty(k, shows(k));
        o.add("events", ev);
        return o;
    }

    private static boolean flag(JsonObject o, String k, boolean dflt) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean() ? e.getAsBoolean() : dflt;
    }
}
