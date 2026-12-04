package net.ikelene.bonfire.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class BonfireCore {
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private final Platform platform;
    private final Config config = new Config();
    private final ScheduledExecutorService sched = Executors.newSingleThreadScheduledExecutor(threads("bonfire-gw-sched"));
    private final ConsoleCapture capture = new ConsoleCapture(this);
    private final Commands commands = new Commands(this);
    private final Skins skins = new Skins();
    private final long startedAt = System.currentTimeMillis();

    private Identity identity;
    private GatewayClient gateway;
    private BackendBridge backend;

    private final Channels channels = new Channels(this);
    private volatile StatusSnapshot status = new StatusSnapshot();
    private volatile JsonObject told;
    private volatile JsonObject linked;
    private volatile String pairingTag;
    private volatile boolean everReady;
    private volatile boolean bannerShown;

    private volatile List<Segment> motd = new ArrayList<>();
    private volatile byte[] iconPng;
    private volatile String iconSha;
    private volatile int maxPlayers;
    private volatile boolean onlineMode = true;

    private ScheduledFuture<?> statusDebounce;
    private final Object statusLock = new Object();

    public BonfireCore(Platform platform) {
        this.platform = platform;
    }

    static ThreadFactory threads(String prefix) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, prefix + "-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    public Platform platform() {
        return platform;
    }

    public Config config() {
        return config;
    }

    public Log log() {
        return platform.log();
    }

    public void noteSkin(UUID uuid, String textureUrl) {
        skins.note(uuid, textureUrl);
    }

    public Commands commands() {
        return commands;
    }

    public Identity identity() {
        return identity;
    }

    public BackendBridge backend() {
        return backend;
    }

    public ScheduledExecutorService scheduler() {
        return sched;
    }

    public boolean gatewayReady() {
        return gateway != null && gateway.isReady();
    }

    GatewayClient gateway() {
        return gateway;
    }

    public JsonObject linked() {
        return linked;
    }

    public String pairingTag() {
        return pairingTag != null ? pairingTag : identity != null ? identity.pairingTag() : "?";
    }

    Channels channels() {
        return channels;
    }

    /** Someone has the console in a channel, so its lines go to Ember. */
    void consoleWanted(boolean yes) {
        capture.setActive(yes && config.consoleEnabled());
    }

    public void init() {
        config.load(platform.dataDir(), log());
        try {
            identity = Identity.loadOrCreate(platform.dataDir());
        } catch (Exception e) {
            log().error("[Ember Link] Could not load or create identity.properties", e);
        }
        if (platform.mode() == Mode.PROXIED) backend = new BackendBridge(this);
    }

    public void start() {
        if (platform.mode() == Mode.PROXIED) {
            log().info("[Ember Link] Proxied mode: player events go through Velocity; this backend connects separately for its console.");
        }
        if (identity == null) {
            log().error("[Ember Link] No identity, not connecting to Ember.");
            return;
        }
        refreshStatic();
        if (config.consoleEnabled()) capture.attach(sched, platform.serverClassLoader());
        gateway = new GatewayClient(this, sched);
        log().info("[Ember Link] Connecting to Ember at " + config.serverLabel() + "... Pairing tag: " + identity.pairingTag());
        gateway.connect();
        sched.scheduleAtFixedRate(() -> collectStatus(false), 60, 60, TimeUnit.SECONDS);
    }

    public void stop() {
        if (gateway != null) {
            if (gateway.isReady()) {
                serverEvent("server_stop", null);
                gateway.send("offline", new JsonObject());
            }
            gateway.stop();
        }
        capture.detach();
        sched.shutdownNow();
    }

    public void reload() {
        config.load(platform.dataDir(), log());
        if (gateway != null) {
            platform.runSync(() -> {
                refreshStatic();
                gateway.reconnectNow();
            });
        }
    }

    void switchServer(String value) throws java.io.IOException {
        config.saveServer(platform.dataDir(), value, log());
        linked = null;
        everReady = false;
        bannerShown = false;
        pairingTag = null;
        log().info("[Ember Link] Ember server set to " + config.serverLabel() + ".");
        if (gateway != null) {
            platform.runSync(() -> {
                refreshStatic();
                gateway.reconnectNow();
            });
        }
    }

    void regenerateIdentity() {
        try {
            Identity.delete(platform.dataDir());
            identity = Identity.loadOrCreate(platform.dataDir());
            pairingTag = identity.pairingTag();
            linked = null;
            log().info("[Ember Link] New identity created. Pairing tag: " + identity.pairingTag());
            if (gateway != null) gateway.reconnectNow();
        } catch (Exception e) {
            log().error("[Ember Link] Could not create a new identity", e);
        }
    }

    private void refreshStatic() {
        try {
            motd = Segments.clampMotd(platform.motd());
            maxPlayers = platform.maxPlayers();
            onlineMode = platform.onlineMode();
        } catch (Throwable t) {
            log().warn("[Ember Link] Could not read MOTD: " + t);
        }
        try {
            byte[] png = platform.serverIconPng();
            if (png != null && validIcon(png)) {
                iconPng = png;
                iconSha = hex(MessageDigest.getInstance("SHA-256").digest(png));
            } else {
                iconPng = null;
                iconSha = null;
            }
        } catch (Throwable t) {
            iconPng = null;
            iconSha = null;
        }
    }

    static boolean validIcon(byte[] png) {
        if (png.length < 24 || png.length > 36 * 1024) return false;
        byte[] magic = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        for (int i = 0; i < 8; i++) if (png[i] != magic[i]) return false;
        int w = ((png[16] & 0xff) << 24) | ((png[17] & 0xff) << 16) | ((png[18] & 0xff) << 8) | (png[19] & 0xff);
        int h = ((png[20] & 0xff) << 24) | ((png[21] & 0xff) << 16) | ((png[22] & 0xff) << 8) | (png[23] & 0xff);
        return w > 0 && h > 0 && w <= 64 && h <= 64;
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    public static byte[] readIcon(Path p) {
        try {
            return Files.isRegularFile(p) ? Files.readAllBytes(p) : null;
        } catch (Exception e) {
            return null;
        }
    }

    JsonObject buildIdentify(String nonce) {
        JsonObject d = info();
        told = d.deepCopy();
        d.addProperty("v", 2);
        d.addProperty("key", identity.publicKeyB64());
        d.addProperty("sig", identity.signHandshake(nonce));
        if (iconSha != null) d.addProperty("icon_sha256", iconSha);
        return d;
    }

    /** What Ember shows about this server in its lists. */
    private JsonObject info() {
        JsonObject app = new JsonObject();
        app.addProperty("id", "minecraft");
        app.addProperty("name", "Minecraft");
        app.addProperty("icon", "pickaxe");
        app.addProperty("version", Text.clamp(platform.modVersion(), 20));
        JsonObject d = new JsonObject();
        d.add("app", app);
        d.addProperty("name", serverName());
        d.addProperty("about", Text.clamp((platform.mode() == Mode.PROXIED ? "Behind a proxy, " : "") + platform.software() + " " + platform.mcVersion(), 200));
        d.addProperty("listing", config.listing());
        return d;
    }

    /** The first line of its MOTD. */
    String serverName() {
        String s = Segments.plain(motd).strip().split("\\R", 2)[0].replaceAll("\\s+", " ").trim();
        return s.isEmpty() ? "Minecraft server" : Text.clamp(s, 80);
    }

    Views.Facts facts() {
        Views.Facts f = new Views.Facts();
        f.mode = platform.mode();
        f.platform = platform.platformId();
        f.version = platform.mcVersion();
        f.address = config.publicAddress();
        f.startedAt = startedAt;
        f.chat = config.chatEnabled();
        f.events = config.eventsEnabled();
        f.console = config.consoleEnabled() && capture.available();
        f.exec = config.consoleExecEnabled();
        f.status = status;
        return f;
    }

    void onReady(JsonObject d) {
        String iid = str(d, "iid");
        if (iid != null && identity != null && !iid.equals(identity.iid())) {
            log().warn("[Ember Link] Ember computed a different instance id (" + iid + ") than this server (" + identity.iid() + ")");
        }
        String tag = str(d, "pairing_tag");
        if (tag != null) pairingTag = tag;
        JsonElement l = d.get("linked");
        JsonObject newLinked = l != null && l.isJsonObject() ? l.getAsJsonObject() : null;
        boolean changed = !everReady || (linked == null) != (newLinked == null);
        linked = newLinked;
        everReady = true;
        if (d.has("icon_needed") && d.get("icon_needed").getAsBoolean() && iconPng != null) {
            JsonObject icon = new JsonObject();
            icon.addProperty("png", Base64.getEncoder().encodeToString(iconPng));
            gateway.send("icon", icon);
        }
        if (changed || !bannerShown) {
            bannerShown = true;
            printBanner();
        } else {
            log().info("[Ember Link] Reconnected to Ember.");
        }
        channels.ready(d);
        collectStatus(true);
    }

    void printBanner() {
        JsonObject l = linked;
        String what = platform.mode() == Mode.PROXIED ? "backend console" : "server";
        if (l == null) {
            log().info("[Ember Link] Connected to " + config.serverLabel() + ". Pairing tag: " + pairingTag());
            log().info("[Ember Link] Not linked yet. In Ember, make a channel of the type Dynamic and pick this " + what + " there"
                    + " (the pairing tag is next to it), or make a link code there and run `ember link <code>`.");
        } else {
            log().info("[Ember Link] Linked to " + str(l, "server_name") + " on " + config.serverLabel() + ".");
        }
    }

    void onDisconnected() {
        capture.setActive(false);
        log().warn("[Ember Link] Lost the connection to Ember, reconnecting...");
    }

    void onLinked(JsonObject d) {
        linked = d;
        log().info("[Ember Link] Linked to " + str(d, "server_name") + (str(d, "linked_by") != null ? " by " + str(d, "linked_by") : "") + ".");
        collectStatus(true);
    }

    void onUnlinked(JsonObject d) {
        linked = null;
        channels.clear();
        String by = str(d, "by");
        String user = str(d, "username");
        log().info("[Ember Link] Unlinked from Ember" + (user != null ? " by " + user : "")
                + ("console".equals(by) ? " (from the console)" : "ember".equals(by) ? " (from Ember)" : "")
                + ". Still running as unclaimed. Pairing tag: " + pairingTag());
    }

    void onOrphanLinkResult(JsonObject d) {
        commands.printLinkResult(d, log()::info);
    }

    void onBonfireChat(JsonObject d) {
        if (platform.mode() == Mode.PROXIED || !config.chatEnabled()) return;
        BonfireChat m;
        try {
            m = channels.toGame(d);
        } catch (Exception e) {
            return;
        }
        if (m == null) return;
        List<List<Segment>> lines = ChatFormatter.format(config.chatFormat(), m);
        platform.runSync(() -> {
            try {
                platform.broadcast(lines);
            } catch (Throwable t) {
                log().error("[Ember Link] Could not show an Ember message", t);
            }
        });
    }

    void sendFrame(String op, JsonObject d) {
        if (gateway != null) gateway.send(op, d);
    }

    void request(String op, JsonObject d, java.util.function.Consumer<JsonObject> reply) {
        if (gateway != null) gateway.request(op, d, reply);
    }

    public void chat(UUID uuid, String name, String display, String text, String server, boolean bedrock) {
        if (platform.mode() == Mode.PROXIED || gateway == null || !config.chatEnabled()) return;
        String clean = Text.cleanChat(text).trim();
        if (clean.isEmpty()) return;
        Channels.Post p = by(uuid, name, display, server, bedrock);
        p.text = clean;
        channels.post(p);
    }

    public void playerEvent(String kind, UUID uuid, String name, String display, String server, String from, String text, JsonObject advancement) {
        if (platform.mode() == Mode.PROXIED || gateway == null || !config.eventsEnabled()) return;
        Channels.Post p = by(uuid, name, display, server, false);
        if (Events.player(p, kind, name, server, from, text, advancement)) channels.post(p);
        if (kind.equals("join") || kind.equals("leave") || kind.equals("switch")) requestStatus();
    }

    public void serverEvent(String kind, String server) {
        if (platform.mode() == Mode.PROXIED || gateway == null || !config.eventsEnabled()) return;
        Channels.Post p = new Channels.Post();
        p.name = serverName();
        if (Events.server(p, kind, server)) channels.post(p);
        if (kind.startsWith("backend_")) requestStatus();
    }

    private Channels.Post by(UUID uuid, String name, String display, String server, boolean bedrock) {
        Channels.Post p = new Channels.Post();
        p.name = Text.clamp(display != null && !display.isBlank() ? display : name == null ? "Player" : name, 80);
        String skin = skins.of(uuid); // (Ember makes the head out of the skin itself)
        p.avatar = skin != null ? skin : Views.head(uuid == null ? null : uuid.toString(), name, bedrock, 64);
        if (server != null) p.server = Text.clamp(server, 40);
        return p;
    }

    public static JsonObject advancementJson(String id, String title, String description, String frame) {
        JsonObject a = new JsonObject();
        a.addProperty("id", id);
        a.addProperty("title", Text.clamp(Text.stripSection(title), 120));
        a.addProperty("description", Text.clamp(Text.stripSection(description == null ? "" : description), 240));
        a.addProperty("frame", frame == null ? "task" : frame);
        return a;
    }

    static String hideLinkCode(String cmd) {
        return cmd.replaceFirst("(?is)^((?:[a-z0-9_.-]+:)?(?:ember|bonfire)\\s+link\\s+)\\S.*$", "$1[code]");
    }

    public void localCommand(String source, String by, String command) {
        if (gateway == null || !config.reportLocalCommands() || command == null) return;
        String cmd = command.startsWith("/") ? command.substring(1) : command;
        cmd = cmd.trim();
        if (cmd.isEmpty()) return;
        cmd = hideLinkCode(cmd);
        channels.localCommand(source, by, cmd);
    }

    public void requestStatus() {
        synchronized (statusLock) {
            if (statusDebounce != null && !statusDebounce.isDone()) return;
            statusDebounce = sched.schedule(() -> collectStatus(false), 2, TimeUnit.SECONDS);
        }
    }

    private void collectStatus(boolean force) {
        if (gateway == null || (!gateway.isReady() && !force)) return;
        platform.runSync(() -> {
            StatusSnapshot s;
            try {
                refreshStatic();
                s = platform.status();
            } catch (Throwable t) {
                log().error("[Ember Link] Could not build status", t);
                return;
            }
            s.uptime_s = (System.currentTimeMillis() - startedAt) / 1000;
            s.motd = s.motd == null ? motd : Segments.clampMotd(s.motd);
            if (s.players.list != null && s.players.list.size() > 100) s.players.list = new ArrayList<>(s.players.list.subList(0, 100));
            status = s;
            sched.execute(() -> {
                if (!gateway.isReady()) return;
                JsonObject now = info();
                if (!now.equals(told)) {
                    told = now;
                    gateway.send("info.update", now);
                }
                channels.drawAll();
            });
        });
    }

    static String str(JsonObject o, String k) {
        if (o == null) return null;
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    List<String> statusLines() {
        List<String> out = new ArrayList<>();
        out.add("Ember Link " + platform.modVersion() + " (" + platform.platformId() + ", mode " + platform.mode().name().toLowerCase() + ")");
        if (platform.mode() == Mode.PROXIED) {
            out.add("Proxied: events go through the proxy.");
            out.add("Proxy confirmed: " + (backend != null && backend.proxyConfirmed() ? "yes" : "not yet (hello arrives when a player connects through Velocity)"));
        }
        if (gateway == null) {
            out.add("Connection: not started");
        } else if (gateway.isReady()) {
            out.add("Connection: connected");
        } else {
            out.add("Connection: " + (gateway.isConnecting() ? "connecting" : "disconnected") + (gateway.lastError().isEmpty() ? "" : " (last error: " + gateway.lastError() + ")"));
        }
        out.add("Ember: " + config.serverLabel());
        JsonObject l = linked;
        out.add("Linked: " + (l == null ? (everReady ? "no (pick this server in a Dynamic channel)" : "unknown (not connected yet)") : str(l, "server_name") + (str(l, "linked_by") != null ? " (by " + str(l, "linked_by") + ")" : "")));
        if (identity != null) out.add("Instance: " + identity.iid() + "   Pairing tag: " + pairingTag());
        out.add("Listing: " + config.listing() + "   Synced chat: " + (channels.any(ChannelState.CHAT) ? "yes" : "no channel uses it"));
        out.add("Console in Ember: " + (channels.any(ChannelState.CONSOLE) ? "yes" : "no channel uses it") + "   Running commands: " + (config.consoleExecEnabled() ? "enabled" : "disabled"));
        return out;
    }
}
