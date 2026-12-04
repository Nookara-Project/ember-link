package net.ikelene.bonfire.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ViewsTest {
    private static Views.Facts facts() {
        Views.Facts f = new Views.Facts();
        f.platform = "paper";
        f.version = "1.21.11";
        f.address = "play.example.net";
        f.startedAt = 1000;
        f.status.motd = List.of(Segment.of("Survival", "#55ff55"));
        f.status.players.online = 1;
        f.status.players.max = 20;
        f.status.players.list.add(new StatusSnapshot.PlayerEntry("069a79f4-44e9-4726-a5be-fca90e38aaf5", "Notch", null, null));
        return f;
    }

    private static JsonObject obj(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    /** Every part of a type, however deep it is. */
    private static List<JsonObject> all(JsonElement in, String type) {
        List<JsonObject> out = new ArrayList<>();
        if (in.isJsonArray()) for (JsonElement e : in.getAsJsonArray()) out.addAll(all(e, type));
        if (in.isJsonObject()) {
            JsonObject o = in.getAsJsonObject();
            if (type.equals(BonfireCore.str(o, "type"))) out.add(o);
            for (String k : o.keySet()) if (!o.get(k).isJsonPrimitive()) out.addAll(all(o.get(k), type));
        }
        return out;
    }

    @Test
    void aNewChannelAsksWhatItIsFor() {
        Views.Facts f = facts();
        JsonObject v = Views.of(ChannelState.from(new JsonObject()), f);
        assertEquals("managers", BonfireCore.str(v, "access"));
        assertEquals(3, all(v, "list").get(0).getAsJsonArray("items").size());
        f.mode = Mode.PROXIED; // (chat goes through the proxy)
        assertEquals(2, all(Views.of(new ChannelState(), f), "list").get(0).getAsJsonArray("items").size());
    }

    @Test
    void joinInfo() {
        JsonObject v = Views.of(ChannelState.from(obj("{'purpose':'info','address':'','show_players':true}")), facts());
        assertEquals("ui", BonfireCore.str(v, "mode"));
        assertEquals("everyone", BonfireCore.str(v, "access"));
        assertEquals("play.example.net", BonfireCore.str(all(v, "code").get(0), "text"));
        assertTrue(v.toString().contains("https://mc-heads.net/avatar/069a79f4-44e9-4726-a5be-fca90e38aaf5/32"));
        JsonObject other = Views.of(ChannelState.from(obj("{'purpose':'info','address':'mc.example.org','show_players':false}")), facts());
        assertEquals("mc.example.org", BonfireCore.str(all(other, "code").get(0), "text"));
        assertFalse(other.toString().contains("Notch"));
    }

    @Test
    void chatAndConsole() {
        Views.Facts f = facts();
        JsonObject chat = Views.of(ChannelState.from(obj("{'purpose':'chat'}")), f);
        assertEquals("chat", BonfireCore.str(chat, "mode"));
        assertFalse(chat.has("readonly"));
        JsonObject con = Views.of(ChannelState.from(obj("{'purpose':'console'}")), f);
        assertEquals("managers", BonfireCore.str(con, "access"));
        assertEquals("console", BonfireCore.str(all(con, "log").get(0), "id"));
        assertEquals(1, all(con, "input").size());
        f.exec = false;
        assertEquals(0, all(Views.of(ChannelState.from(obj("{'purpose':'console'}")), f), "input").size());
        f.chat = false;
        assertTrue(Views.of(ChannelState.from(obj("{'purpose':'chat'}")), f).get("readonly").getAsBoolean());
    }

    @Test
    void settingsComeBackAsTheyWere() {
        ChannelState s = ChannelState.from(obj("{'purpose':'chat','address':'a.b','show_server_tag':false,'events':{'join':false}}"));
        JsonObject form = Views.settings("chat", s, facts());
        JsonObject values = new JsonObject();
        for (JsonObject t : all(form, "toggle")) values.add(BonfireCore.str(t, "id"), t.get("value"));
        for (JsonObject t : all(form, "input")) values.add(BonfireCore.str(t, "id"), t.get("value"));
        assertFalse(values.has("events.switch")); // only a proxy has those
        assertEquals(s.json(), s.with("chat", values).json());
        values.addProperty("events.join", true);
        assertTrue(s.with("chat", values).shows("join"));
        assertEquals("info", s.with("info", new JsonObject()).purpose);
    }

    @Test
    void whatHappensInTheGame() {
        Channels.Post p = new Channels.Post();
        assertTrue(Events.player(p, "death", "Steve", "survival", null, "Steve was slain by *Bob*", null));
        assertEquals("was slain by \\*Bob\\*", p.text);
        p.name = "Steve";
        p.server = "survival";
        JsonObject m = Channels.message("c1", p, true);
        assertEquals("event", BonfireCore.str(m, "style"));
        JsonArray badges = m.getAsJsonObject("author").getAsJsonArray("badges");
        assertEquals("survival", BonfireCore.str(badges.get(0).getAsJsonObject(), "text"));
        assertFalse(Channels.message("c1", p, false).getAsJsonObject("author").has("badges"));
        assertTrue(Events.player(p, "advancement", "Steve", null, null, null, BonfireCore.advancementJson("x", "Diamonds!", "", "task")));
        assertEquals("has made the advancement **Diamonds!**", p.text);
        assertFalse(Events.player(p, "nonsense", "Steve", null, null, null, null));
    }

    @Test
    void heads() {
        assertEquals("https://mc-heads.net/avatar/Bob_B/64", Views.head("00000000-0000-0000-0009-000000000001", ".Bob B", false, 64));
        assertEquals("https://mc-heads.net/avatar/MHF_Steve/64", Views.head(null, "../x", false, 64));
    }
}
