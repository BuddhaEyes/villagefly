package villagefly;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WeightedRandomChestContent;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.World;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.common.ChestGenHooks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.EntityInteractEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;

@Mod(modid = "villageflymap", name = "VillageFly", version = "1.3", clientSideOnly = true)
public class VillageFly {
    private static final float FLY_SPEED = 0.25f; // normal is 0.05
    private final KeyBinding done = new KeyBinding("Mark village completed", Keyboard.KEY_V, "VillageFly");
    private final KeyBinding fly = new KeyBinding("Toggle flight", Keyboard.KEY_B, "VillageFly");
    private final AtomicInteger flightToggles = new AtomicInteger();
    private boolean flightEnabled;
    private World flightWorld;
    private final Set<String> completed = new HashSet<String>();
    private final File save = new File("villagefly_completed.txt");
    private volatile int[] target; // {x, z}
    private volatile boolean markRequested;
    private int ticks;
    private volatile String data = "null"; // [x, z, yaw, villageX, villageZ]

    private static final String PAGE = "<!doctype html><title>VillageFly map</title>"
        + "<body style='background:#111;color:#fff;font:20px sans-serif;text-align:center'>"
        + "<canvas id=c width=400 height=400></canvas><p id=t>Waiting for game</p><script>"
        + "var g=c.getContext('2d');function line(x,y,col){g.strokeStyle=col;g.lineWidth=5;"
        + "g.beginPath();g.moveTo(200,200);g.lineTo(200+x,200+y);g.stroke()}"
        + "setInterval(function(){fetch('/data').then(function(r){return r.json()}).then(function(d){"
        + "g.clearRect(0,0,400,400);g.fillStyle='#fff';g.fillText('N',196,14);"
        + "if(!d){t.textContent='Open a singleplayer world';return}"
        + "var a=d[2]*Math.PI/180;line(-Math.sin(a)*70,Math.cos(a)*70,'#fff');"
        + "if(d[3]===undefined){t.textContent='Searching for village';return}"
        + "var x=d[3]-d[0],z=d[4]-d[1],n=Math.hypot(x,z)||1;line(x/n*170,z/n*170,'#3f3');"
        + "t.textContent=Math.round(n)+' blocks to village ('+d[3]+', '+d[4]+')'})"
        + ".catch(function(){t.textContent='Game not running'})},200)</script>";

    private void startMap() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 8765), 0);
            s.createContext("/", new HttpHandler() {
                public void handle(HttpExchange x) throws IOException {
                    boolean d = x.getRequestURI().getPath().equals("/data");
                    byte[] b = (d ? data : PAGE).getBytes("UTF-8");
                    x.getResponseHeaders().set("Content-Type", d ? "application/json" : "text/html; charset=utf-8");
                    x.sendResponseHeaders(200, b.length);
                    x.getResponseBody().write(b);
                    x.close();
                }
            });
            s.start();
        } catch (IOException ex) { ex.printStackTrace(); }
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent e) {
        startMap();
        ClientRegistry.registerKeyBinding(done);
        ClientRegistry.registerKeyBinding(fly);
        MinecraftForge.EVENT_BUS.register(this);
        FMLCommonHandler.instance().bus().register(this);
        ChestGenHooks.addItem(ChestGenHooks.VILLAGE_BLACKSMITH,
            new WeightedRandomChestContent(new ItemStack(Items.diamond), 1, 3, 60));
        ChestGenHooks.addItem(ChestGenHooks.VILLAGE_BLACKSMITH,
            new WeightedRandomChestContent(new ItemStack(Items.emerald), 1, 4, 50));
        ChestGenHooks.addItem(ChestGenHooks.VILLAGE_BLACKSMITH,
            new WeightedRandomChestContent(new ItemStack(Items.gold_ingot), 2, 6, 40));
        try {
            if (save.exists()) completed.addAll(Files.readAllLines(save.toPath(), java.nio.charset.Charset.forName("UTF-8")));
        } catch (IOException ex) { ex.printStackTrace(); }
    }

    @SubscribeEvent
    public void client(TickEvent.ClientTickEvent e) {
        EntityPlayer p = Minecraft.getMinecraft().thePlayer;
        if (p == null) { target = null; data = "null"; return; }
        int[] t = target;
        data = "[" + p.posX + "," + p.posZ + "," + p.rotationYaw
                + (t == null ? "" : "," + t[0] + "," + t[1]) + "]";
    }

    @SubscribeEvent
    public void key(InputEvent.KeyInputEvent e) {
        if (done.isPressed()) markRequested = true;
        if (fly.isPressed() && Minecraft.getMinecraft().isSingleplayer()
            && Minecraft.getMinecraft().thePlayer != null) flightToggles.incrementAndGet();
    }

    @SubscribeEvent
    public void trade(EntityInteractEvent event) {
        if (event.entityPlayer.worldObj.isRemote || !Minecraft.getMinecraft().isSingleplayer()
                || !(event.target instanceof EntityVillager)) return;
        EntityVillager villager = (EntityVillager) event.target;
        if (villager.getProfession() != 2 || villager.isChild()) return;
        MerchantRecipeList recipes = villager.getRecipes(event.entityPlayer);
        for (MerchantRecipe recipe : recipes) {
            if (recipe.getItemToSell().getItem() == Items.ender_eye) return;
        }
        recipes.add(new MerchantRecipe(new ItemStack(Items.emerald, 9), new ItemStack(Items.ender_eye)));
    }

    // Runs on the singleplayer server thread
    @SubscribeEvent
    public void server(TickEvent.PlayerTickEvent e) {
        if (e.player.worldObj.isRemote || e.phase != TickEvent.Phase.END) return;
        EntityPlayer localPlayer = Minecraft.getMinecraft().thePlayer;
        if (localPlayer == null || !e.player.getUniqueID().equals(localPlayer.getUniqueID())
                || !(e.player instanceof EntityPlayerMP)) return;
        EntityPlayerMP player = (EntityPlayerMP) e.player;
        if (flightWorld != player.worldObj) {
            flightWorld = player.worldObj;
            flightEnabled = false;
            flightToggles.set(0);
        }
        if (player.theItemInWorldManager.getGameType() == WorldSettings.GameType.SURVIVAL) {
            if ((flightToggles.getAndSet(0) & 1) != 0) flightEnabled = !flightEnabled;
            if (player.capabilities.allowFlying != flightEnabled
                    || player.capabilities.isFlying != flightEnabled) {
                player.capabilities.allowFlying = flightEnabled;
                player.capabilities.isFlying = flightEnabled;
                player.capabilities.setFlySpeed(flightEnabled ? FLY_SPEED : 0.05f);
                player.sendPlayerAbilities();
            }
        } else {
            flightEnabled = false;
            flightToggles.set(0);
        }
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
}
