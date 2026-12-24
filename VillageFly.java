package villagefly;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;

@Mod(modid = "villagefly", name = "VillageFly", version = "1.0", clientSideOnly = true)
public class VillageFly {
    private static final float FLY_SPEED = 0.25f; // normal is 0.05
    private final KeyBinding done = new KeyBinding("Mark village completed", Keyboard.KEY_V, "VillageFly");
    private final Set<String> completed = new HashSet<String>();
    private final File save = new File("villagefly_completed.txt");
    private volatile int[] target; // {x, z}
    private volatile boolean markRequested;
    private int ticks;

    @Mod.EventHandler
    public void init(FMLInitializationEvent e) {
        ClientRegistry.registerKeyBinding(done);
        MinecraftForge.EVENT_BUS.register(this);
        FMLCommonHandler.instance().bus().register(this);
        try {
            if (save.exists()) completed.addAll(Files.readAllLines(save.toPath(), java.nio.charset.Charset.forName("UTF-8")));
        } catch (IOException ex) { ex.printStackTrace(); }
    }

    // Double-tap space now toggles flight, as in creative
    @SubscribeEvent
    public void client(TickEvent.ClientTickEvent e) {
        EntityPlayer p = Minecraft.getMinecraft().thePlayer;
        if (p == null) { target = null; return; }
        p.capabilities.allowFlying = true;
        p.capabilities.setFlySpeed(FLY_SPEED);
    }

    @SubscribeEvent
    public void key(InputEvent.KeyInputEvent e) {
        if (done.isPressed()) markRequested = true;
    }

    // Runs on the singleplayer server thread
    @SubscribeEvent
    public void server(TickEvent.PlayerTickEvent e) {
        if (e.player.worldObj.isRemote || e.phase != TickEvent.Phase.END) return;
        e.player.capabilities.allowFlying = true;
        if (e.player.dimension != 0) { target = null; return; }
        World w = MinecraftServer.getServer().worldServerForDimension(0);
        if (markRequested && target != null) {
            markRequested = false;
            completed.add(key(w, target[0], target[1]));
            try { Files.write(save.toPath(), completed, java.nio.charset.Charset.forName("UTF-8")); }
            catch (IOException ex) { ex.printStackTrace(); }
            target = null;
            ticks = 0;
        }
        if (ticks++ % 100 == 0) target = find(w, e.player.posX, e.player.posZ);
    }

    private String key(World w, int x, int z) { return w.getSeed() + ":" + x + ":" + z; }

    // Same placement maths as vanilla 1.8 village generation
    private int[] find(World w, double px, double pz) {
        int rx = (int) Math.floor(px / 512), rz = (int) Math.floor(pz / 512);
        int[] best = null;
        double bestDist = Double.MAX_VALUE;
        List<BiomeGenBase> ok = Arrays.asList(BiomeGenBase.plains, BiomeGenBase.desert,
                BiomeGenBase.savanna, BiomeGenBase.taiga);
        for (int x = rx - 8; x <= rx + 8; x++) {
            for (int z = rz - 8; z <= rz + 8; z++) {
                Random r = new Random(x * 341873128712L + z * 132897987541L + w.getSeed() + 10387312L);
                int cx = x * 32 + r.nextInt(24);
                int cz = z * 32 + r.nextInt(24);
                int bx = cx * 16 + 8, bz = cz * 16 + 8;
                double d = (bx - px) * (bx - px) + (bz - pz) * (bz - pz);
                if (d < bestDist && !completed.contains(key(w, bx, bz))
                        && w.getWorldChunkManager().areBiomesViable(bx, bz, 0, ok)) {
                    bestDist = d;
                    best = new int[] {bx, bz};
                }
            }
        }
        return best;
    }

    // North-up minimap: white = facing, green = nearest village
    @SubscribeEvent
    public void hud(RenderGameOverlayEvent.Post e) {
        if (e.type != RenderGameOverlayEvent.ElementType.ALL) return;
        Minecraft mc = Minecraft.getMinecraft();
        int cx = e.resolution.getScaledWidth() - 46, cy = 46;
        Gui.drawRect(cx - 40, cy - 40, cx + 40, cy + 40, 0x90000000);
        mc.fontRendererObj.drawString("N", cx - 3, cy - 38, 0xFFFFFF);
        double yaw = Math.toRadians(mc.thePlayer.rotationYaw);
        for (int i = 0; i <= 14; i += 2) dot(cx - Math.sin(yaw) * i, cy + Math.cos(yaw) * i, 0xFFFFFFFF);
        int[] t = target;
        if (t == null) return;
        double dx = t[0] - mc.thePlayer.posX, dz = t[1] - mc.thePlayer.posZ;
        double dist = Math.sqrt(dx * dx + dz * dz);
        double len = Math.min(32, dist / 8);
        if (dist > 0) dot(cx + dx / dist * len, cy + dz / dist * len, 0xFF00FF00);
        mc.fontRendererObj.drawStringWithShadow((int) dist + "m", cx - 12, cy + 44, 0x55FF55);
    }

    private void dot(double x, double y, int color) {
        Gui.drawRect((int) x - 1, (int) y - 1, (int) x + 2, (int) y + 2, color);
    }
}
