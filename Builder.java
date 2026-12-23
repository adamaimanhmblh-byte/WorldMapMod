package wm;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

public class Builder {
    static final Queue<Runnable> QUEUE = new ConcurrentLinkedQueue<>();
    private static final int R = 120;      // radius in blocks (1 block = 1 meter)
    private static final int CLEAR = 32;   // height cleared above ground

    static void tick() {
        for (int i = 0; i < 600; i++) {
            Runnable job = QUEUE.poll();
            if (job == null) return;
            job.run();
        }
    }

    static void start(MinecraftClient mc, double lat, double lon) {
        MinecraftServer server = mc.getServer();
        if (server == null) {
            say(mc, "Single player only");
            return;
        }
        if (!QUEUE.isEmpty()) {
            say(mc, "Still building, wait");
            return;
        }
        ServerWorld world = server.getWorld(mc.player.getWorld().getRegistryKey());
        BlockPos center = mc.player.getBlockPos().down();
        say(mc, "Downloading map data...");
        Thread t = new Thread(() -> {
            try {
                String a = "(around:" + (R + 20) + "," + lat + "," + lon + ");";
                String q = "[out:json][timeout:60];(way[\"building\"]" + a + "way[\"highway\"]" + a
                        + "way[\"natural\"=\"water\"]" + a + "way[\"waterway\"]" + a + ");out geom;";
                HttpRequest req = HttpRequest.newBuilder(URI.create("https://overpass-api.de/api/interpreter"))
                        .header("User-Agent", "WorldMapBuilderMod/1.0")
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString("data=" + URLEncoder.encode(q, StandardCharsets.UTF_8)))
                        .build();
                var res = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() != 200) throw new RuntimeException("server said " + res.statusCode());
                JsonObject json = JsonParser.parseString(res.body()).getAsJsonObject();
                server.execute(() -> {
                    plan(world, center, lat, lon, json);
                    say(mc, "Building...");
                });
            } catch (Exception e) {
                say(mc, "Failed: " + e.getMessage());
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static void say(MinecraftClient mc, String s) {
        mc.execute(() -> {
            if (mc.player != null) mc.player.sendMessage(Text.literal(s), false);
        });
    }

    private static void plan(ServerWorld w, BlockPos c, double lat, double lon, JsonObject json) {
        // 1) flat ground
        for (int x = -R; x <= R; x++) {
            for (int z = -R; z <= R; z++) {
                int fx = x, fz = z;
                QUEUE.add(() -> {
                    set(w, c, fx, -1, fz, Blocks.DIRT);
                    set(w, c, fx, 0, fz, Blocks.GRASS_BLOCK);
                    for (int y = 1; y <= CLEAR; y++) set(w, c, fx, y, fz, Blocks.AIR);
                });
            }
        }
        // 2) map features: water first, then roads, then buildings
        List<Runnable> roads = new ArrayList<>(), houses = new ArrayList<>();
        for (JsonElement el : json.getAsJsonArray("elements")) {
            JsonObject way = el.getAsJsonObject();
            if (!way.has("geometry") || !way.has("tags")) continue;
            JsonObject tags = way.getAsJsonObject("tags");
            List<int[]> pts = new ArrayList<>();
            for (JsonElement g : way.getAsJsonArray("geometry")) {
                JsonObject p = g.getAsJsonObject();
                int x = (int) Math.round((p.get("lon").getAsDouble() - lon) * 111320 * Math.cos(Math.toRadians(lat)));
                int z = (int) Math.round(-(p.get("lat").getAsDouble() - lat) * 110540);
                pts.add(new int[]{x, z});
            }
            if (tags.has("building")) {
                houses.add(() -> building(w, c, pts, height(tags)));
            } else if (tags.has("highway")) {
                String k = tags.get("highway").getAsString();
                int width = k.matches("motorway|trunk|primary") ? 4 : k.matches("footway|path|steps") ? 1 : 2;
                roads.add(() -> line(w, c, pts, width, Blocks.GRAY_CONCRETE));
            } else if (tags.has("natural")) {
                QUEUE.add(() -> fill(w, c, pts, 0, Blocks.WATER));
            } else {
                QUEUE.add(() -> line(w, c, pts, 3, Blocks.WATER));
            }
        }
        QUEUE.addAll(roads);
        QUEUE.addAll(houses);
    }

    private static int height(JsonObject tags) {
        try {
            if (tags.has("building:levels")) {
                return Math.min(CLEAR - 2, Math.max(1, Integer.parseInt(tags.get("building:levels").getAsString())) * 3);
            }
        } catch (NumberFormatException ignored) { }
        return 6;
    }

    private static void line(ServerWorld w, BlockPos c, List<int[]> pts, int half, Block b) {
        for (int i = 1; i < pts.size(); i++) {
            int[] p = pts.get(i - 1), q = pts.get(i);
            int steps = Math.max(1, Math.max(Math.abs(q[0] - p[0]), Math.abs(q[1] - p[1])));
            for (int s = 0; s <= steps; s++) {
                int x = p[0] + (q[0] - p[0]) * s / steps, z = p[1] + (q[1] - p[1]) * s / steps;
                for (int dx = -half; dx <= half; dx++)
                    for (int dz = -half; dz <= half; dz++) set(w, c, x + dx, 0, z + dz, b);
            }
        }
    }

    private static void fill(ServerWorld w, BlockPos c, List<int[]> pts, int y, Block b) {
        for (int x = -R; x <= R; x++) {
            for (int z = -R; z <= R; z++) {
                boolean in = false;
                for (int i = 0, j = pts.size() - 1; i < pts.size(); j = i++) {
                    int[] p = pts.get(i), q = pts.get(j);
                    if ((p[1] > z) != (q[1] > z)
                            && x < (double) (q[0] - p[0]) * (z - p[1]) / (q[1] - p[1]) + p[0]) in = !in;
                }
                if (in) set(w, c, x, y, z, b);
            }
        }
    }

    private static void building(ServerWorld w, BlockPos c, List<int[]> pts, int h) {
        for (int i = 1; i < pts.size(); i++) {
            int[] p = pts.get(i - 1), q = pts.get(i);
            int steps = Math.max(1, Math.max(Math.abs(q[0] - p[0]), Math.abs(q[1] - p[1])));
            for (int s = 0; s <= steps; s++) {
                int x = p[0] + (q[0] - p[0]) * s / steps, z = p[1] + (q[1] - p[1]) * s / steps;
                for (int y = 1; y <= h; y++) {
                    boolean window = y % 3 == 2 && s % 3 == 1;
                    set(w, c, x, y, z, window ? Blocks.GLASS : Blocks.BRICKS);
                }
            }
        }
        fill(w, c, pts, h + 1, Blocks.SMOOTH_STONE);
    }

    private static void set(ServerWorld w, BlockPos c, int x, int y, int z, Block b) {
        if (Math.abs(x) > R || Math.abs(z) > R) return;
        BlockPos pos = c.add(x, y, z);
        BlockState state = b.getDefaultState();
        if (w.getBlockState(pos) != state) w.setBlockState(pos, state, Block.NOTIFY_LISTENERS);
    }
}
