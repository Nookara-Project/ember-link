package net.ikelene.bonfire.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Collection;
import java.util.Map;

/**
 * Builds Ember UI (ember-server PROTOCOL.md 18.3 and 18.4): views and the parts in them. It is data, Ember's clients draw it.
 * <pre>Ui.part("card").set("title", "Survival").add(Ui.part("code").set("text", "play.example.net"))</pre>
 * A null value is left out.
 */
public final class Ui {
    private final JsonObject json = new JsonObject();

    private Ui() {
    }

    /** One part: text, card, button, input... */
    public static Ui part(String type) {
        return new Ui().set("type", type);
    }

    /** A plain object: a list item, a badge, an option, a notice. */
    public static Ui obj() {
        return new Ui();
    }

    /** A page: everything in it is in {@code body}. */
    public static Ui page(boolean managersOnly) {
        return new Ui().set("mode", "ui").set("access", managersOnly ? "managers" : "everyone").set("body", new JsonArray());
    }

    /** An ordinary Ember chat with {@code header} above it. */
    public static Ui chat() {
        return new Ui().set("mode", "chat").set("access", "everyone").set("header", new JsonArray());
    }

    public static Ui text(Object text) {
        return part("text").set("text", text);
    }

    public static Ui muted(String text) {
        return text(text).set("tone", "muted");
    }

    public static Ui heading(String text, int level) {
        return part("heading").set("text", text).set("level", level);
    }

    public static Ui notice(String tone, String text) {
        return part("notice").set("tone", tone).set("text", text);
    }

    public static Ui badge(String text, String tone, String icon) {
        return obj().set("text", text).set("tone", tone).set("icon", icon);
    }

    /** {@code style}: primary, secondary, danger or link. */
    public static Ui button(String id, String label, String icon, String style) {
        return part("button").set("id", id).set("label", label).set("icon", icon).set("style", style);
    }

    public static Ui toggle(String id, String label, String hint, boolean on) {
        return part("toggle").set("id", id).set("label", label).set("hint", hint).set("value", on);
    }

    public Ui set(String key, Object value) {
        JsonElement v = toJson(value);
        if (v != null) json.add(key, v);
        return this;
    }

    /** Puts parts in this one: in a page its body, in a chat its header, else its children. */
    public Ui add(Ui... parts) {
        String key = json.has("body") ? "body" : json.has("header") ? "header" : "children";
        if (!json.has(key)) json.add(key, new JsonArray());
        for (Ui p : parts) if (p != null) json.getAsJsonArray(key).add(p.json);
        return this;
    }

    public Ui addIf(boolean yes, Ui... parts) {
        return yes ? add(parts) : this;
    }

    public JsonObject json() {
        return json;
    }

    private static JsonElement toJson(Object v) {
        if (v == null) return null;
        if (v instanceof Ui) return ((Ui) v).json;
        if (v instanceof JsonElement) return (JsonElement) v;
        if (v instanceof Collection) {
            JsonArray a = new JsonArray();
            for (Object o : (Collection<?>) v) {
                JsonElement e = toJson(o);
                if (e != null) a.add(e);
            }
            return a;
        }
        if (v instanceof Map) {
            JsonObject o = new JsonObject();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                JsonElement x = toJson(e.getValue());
                if (x != null) o.add(String.valueOf(e.getKey()), x);
            }
            return o;
        }
        return BonfireCore.GSON.toJsonTree(v);
    }
}
