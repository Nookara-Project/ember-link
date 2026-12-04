package net.ikelene.bonfire.core;

import com.google.gson.JsonObject;

/** Things that happen in the game, as a line in a chat ("Steve" + "joined the game"). */
final class Events {
    private Events() {
    }

    /** False: there is nothing to say about it. */
    static boolean player(Channels.Post p, String kind, String name, String server, String from, String text, JsonObject advancement) {
        switch (kind) {
            case "join":
                return fill(p, "join", "log-in", "success", "joined the game");
            case "leave":
                return fill(p, "leave", "log-out", "neutral", "left the game");
            case "death": {
                String t = Text.clamp(Text.stripSection(text == null || text.isBlank() ? "died" : text), 512);
                if (name != null && t.startsWith(name + " ")) t = t.substring(name.length() + 1);
                return fill(p, "death", "skull", "danger", plain(t));
            }
            case "advancement": {
                JsonObject a = advancement == null ? new JsonObject() : advancement;
                String title = BonfireCore.str(a, "title");
                if (title == null || title.isBlank()) title = BonfireCore.str(a, "id");
                String frame = String.valueOf(BonfireCore.str(a, "frame"));
                String did = frame.equals("challenge") ? "has completed the challenge" : frame.equals("goal") ? "has reached the goal" : "has made the advancement";
                return fill(p, "advancement", "award", frame.equals("challenge") ? "accent" : "warning", did + " **" + plain(title == null ? "?" : title) + "**");
            }
            case "switch":
                p.server = null; // (it is in the text)
                return fill(p, "switch", "shuffle", "neutral", "moved from " + plain(from == null ? "another server" : from) + " to " + plain(server == null ? "another server" : server));
            default:
                return false;
        }
    }

    static boolean server(Channels.Post p, String kind, String server) {
        String name = plain(server == null ? "A server" : server);
        switch (kind) {
            case "server_start":
                return fill(p, "server", "power", "success", "started");
            case "server_stop":
                return fill(p, "server", "power", "danger", "stopped");
            case "backend_up":
                return fill(p, "server", "power", "success", name + " is back online");
            case "backend_down":
                return fill(p, "server", "power", "danger", name + " went offline");
            default:
                return false;
        }
    }

    private static boolean fill(Channels.Post p, String event, String icon, String tone, String text) {
        p.event = event;
        p.icon = icon;
        p.tone = tone;
        p.text = text;
        return true;
    }

    /** Markdown in names and titles stays what it says. */
    static String plain(String s) {
        return s.replaceAll("([*_~|`\\\\\\[\\]])", "\\\\$1");
    }
}
