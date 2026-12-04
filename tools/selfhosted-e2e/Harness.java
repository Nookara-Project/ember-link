import net.ikelene.bonfire.core.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

public class Harness {
    static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    public static void main(String[] a) throws Exception {
        Path dir = Path.of(a[0]);
        Log log = new Log() {
            public void info(String m) { System.out.println("LOG " + m); }
            public void warn(String m) { System.out.println("WARN " + m); }
            public void error(String m, Throwable t) { System.out.println("ERR " + m + (t == null ? "" : " " + t)); }
        };
        Map<String, StatusSnapshot.PlayerEntry> online = new java.util.concurrent.ConcurrentSkipListMap<>();
        Platform p = new Platform() {
            public String platformId() { return "paper"; }
            public String software() { return "Harness"; }
            public String mcVersion() { return "1.21.11"; }
            public String modVersion() { return "0.3.0"; }
            public Path dataDir() { return dir; }
            public Log log() { return log; }
            public StatusSnapshot status() { StatusSnapshot s = new StatusSnapshot(); s.version = "1.21.11"; s.motd = motd(); s.tps = 20.0; s.players.max = 20; s.players.list.addAll(online.values()); s.players.online = online.size(); return s; }
            public byte[] serverIconPng() { return a.length > 1 ? BonfireCore.readIcon(Path.of(a[1])) : null; }
            public List<Segment> motd() { return Segments.fromLegacy("§a§lFox Survival§r\n§7a harness, not a real server"); }
            public int maxPlayers() { return 20; }
            public boolean onlineMode() { return true; }
            public void broadcast(List<List<Segment>> lines) { StringBuilder b = new StringBuilder(); for (List<Segment> l : lines) for (Segment s : l) b.append(s.text); System.out.println("BROADCAST " + b); }
            public CompletableFuture<CommandResult> runConsoleCommand(String cmd) { return CompletableFuture.completedFuture(cmd.startsWith("bad") ? CommandResult.fail("error", List.of("Unknown command: " + cmd)) : CommandResult.ok(List.of("ran: " + cmd))); }
            public void runSync(Runnable r) { r.run(); }
            public Mode mode() { return Mode.STANDALONE; }
        };
        BonfireCore core = new BonfireCore(p);
        core.init();
        Commands.Sender console = new Commands.Sender() {
            public boolean isConsole() { return true; }
            public boolean mayStatus() { return true; }
            public void send(String line) { System.out.println("CMD " + line); }
        };
        core.start();
        System.out.println("TAG " + core.identity().pairingTag() + " IID " + core.identity().iid());
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        for (String line; (line = in.readLine()) != null; ) {
            if (line.startsWith("chat ")) core.chat(NOTCH, "Notch", "Notch", line.substring(5), null, false);
            else if (line.startsWith("join ")) { online.put(line.substring(5), new StatusSnapshot.PlayerEntry(NOTCH.toString(), line.substring(5), null, null)); core.playerEvent("join", NOTCH, line.substring(5), null, null, null, null, null); }
            else if (line.startsWith("leave ")) { online.remove(line.substring(6)); core.playerEvent("leave", NOTCH, line.substring(6), null, null, null, null, null); }
            else if (line.startsWith("die ")) core.playerEvent("death", NOTCH, "Notch", null, null, null, "Notch " + line.substring(4), null);
            else if (line.startsWith("adv ")) core.playerEvent("advancement", NOTCH, "Notch", null, null, null, null, BonfireCore.advancementJson("x", line.substring(4), "", "task"));
            else if (line.startsWith("typed ")) core.localCommand("console", "CONSOLE", line.substring(6));
            else core.commands().execute(console, line.trim().split("\\s+"));
            System.out.println("DONE");
        }
        core.stop();
    }
}
