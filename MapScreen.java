package wm;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.*;

public class MapScreen extends Screen {
    // Start view: Egypt
    private static double lat = 30.8, lon = 31.2;
    private static int zoom = 6;
    private static final Map<String, Identifier> TILES = new ConcurrentHashMap<>();
    private static final java.util.Set<String> LOADING = ConcurrentHashMap.newKeySet();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "wm-tiles");
        t.setDaemon(true);
        return t;
    });
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private boolean dragged;

    public MapScreen() { super(Text.literal("World Map")); }

    private double worldSize() { return 256.0 * (1 << zoom); }
    private double toX(double lo) { return (lo + 180) / 360 * worldSize(); }
    private double toY(double la) {
        double r = Math.toRadians(la);
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * worldSize();
    }
    private double toLon(double x) { return x / worldSize() * 360 - 180; }
    private double toLat(double y) {
        return Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * y / worldSize()))));
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        renderBackground(ctx);
        double left = toX(lon) - width / 2.0, top = toY(lat) - height / 2.0;
        int n = 1 << zoom;
        for (int tx = (int) Math.floor(left / 256); tx * 256 < left + width; tx++) {
            for (int ty = (int) Math.floor(top / 256); ty * 256 < top + height; ty++) {
                if (ty < 0 || ty >= n) continue;
                Identifier id = tile(zoom, Math.floorMod(tx, n), ty);
                if (id != null) {
                    ctx.drawTexture(id, (int) (tx * 256 - left), (int) (ty * 256 - top), 0, 0, 256, 256, 256, 256);
                }
            }
        }
        ctx.drawCenteredTextWithShadow(textRenderer,
                "Drag = move | Scroll = zoom | Click = build (zoom 15+)   zoom " + zoom,
                width / 2, 8, 0xFFFFFF);
        ctx.drawTextWithShadow(textRenderer, "(c) OpenStreetMap contributors", 4, height - 12, 0xFFFFFF);
        super.render(ctx, mouseX, mouseY, delta);
    }

    private Identifier tile(int z, int x, int y) {
        String k = z + "/" + x + "/" + y;
        Identifier id = TILES.get(k);
        if (id == null && LOADING.add(k)) {
            var mc = net.minecraft.client.MinecraftClient.getInstance();
            POOL.submit(() -> {
                try {
                    HttpRequest req = HttpRequest.newBuilder(URI.create("https://tile.openstreetmap.org/" + k + ".png"))
                            .header("User-Agent", "WorldMapBuilderMod/1.0").build();
                    var res = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
                    try (InputStream in = res.body()) {
                        if (res.statusCode() != 200) return;
                        NativeImage img = NativeImage.read(in);
                        mc.execute(() -> {
                            Identifier tid = new Identifier("worldmapmod", "tile/" + k);
                            mc.getTextureManager().registerTexture(tid, new NativeImageBackedTexture(img));
                            TILES.put(k, tid);
                        });
                    }
                } catch (Exception e) {
                    LOADING.remove(k);
                }
            });
        }
        return id;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        dragged = false;
        return true;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (Math.abs(dx) + Math.abs(dy) > 0.5) dragged = true;
        double x = toX(lon) - dx, y = toY(lat) - dy;
        lon = toLon(x);
        lat = Math.max(-85, Math.min(85, toLat(y)));
        return true;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (!dragged && button == 0) {
            if (zoom < 15) {
                client.player.sendMessage(Text.literal("Zoom in to 15 or more first"), true);
            } else {
                double x = toX(lon) - width / 2.0 + mx, y = toY(lat) - height / 2.0 + my;
                Builder.start(client, toLat(y), toLon(x));
                close();
            }
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double amount) {
        zoom = Math.max(3, Math.min(18, zoom + (amount > 0 ? 1 : -1)));
        return true;
    }
}
