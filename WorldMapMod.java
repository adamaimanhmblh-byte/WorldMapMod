package wm;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

public class WorldMapMod implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        KeyBinding key = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.worldmapmod.open", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G, "category.worldmapmod"));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (key.wasPressed()) {
                if (client.player != null) client.setScreen(new MapScreen());
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> Builder.tick());
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> Builder.QUEUE.clear());
    }
}
