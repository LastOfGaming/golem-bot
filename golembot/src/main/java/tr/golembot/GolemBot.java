package tr.golembot;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.SpawnEggItem;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.*;

/**
 * Demir golem spawner depolarını boşaltır: spawnera sağ tık -> "HEPSİNİ TOPLA" -> kapat
 * -> demirleri yere at -> depo boşalana kadar tekrar. Sohbete hiçbir şey yazmaz.
 */
public class GolemBot implements ClientModInitializer {
    private enum State { IDLE, OPEN, INTERACT, OPEN_WAIT, MENU, COLLECT, COLLECT_WAIT, DROP, WAIT }

    private static State state = State.IDLE;
    private static KeyBinding toggleKey;
    private static KeyBinding speedKey;
    private static int speed = 1;          // 1x, 2x, 3x
    private static Vec3d aim = null;        // obsidyen hedefi
    private static final int OBS_RANGE = 12;

    private static final List<BlockPos> targets = new ArrayList<>();
    private static int idx = 0, timer = 0, round = 0, retries = 0, left = 0;
    private static int menuClicks = 0, menuCooldown = 0;
    private static int lastLeft = Integer.MAX_VALUE;

    // config/golembot.txt
    private static Set<String> dropItems = new HashSet<>(List.of("iron_ingot"));
    private static int intervalMin = 10;
    private static Vec3d dropTarget = null;

    private static String status = "";
    private static String toast = null;
    private static long toastUntil = 0;

    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.golembot.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F6, "category.golembot"));

        speedKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.golembot.speed", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F9, "category.golembot"));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (speedKey.wasPressed()) {
                speed = speed % 3 + 1;
                showToast("Hız: " + speed + "x");
            }
            while (toggleKey.wasPressed()) {
                if (state == State.IDLE) start(mc);
                else stop(mc, "Bot durdu");
            }
            if (state == State.IDLE) return;
            try {
                tick(mc);
            } catch (Exception e) {
                stop(mc, "Hata: " + e.getClass().getSimpleName());
            }
        });

        HudRenderCallback.EVENT.register((ctx, tc) -> render(ctx));
    }

    // ---------- başlat / durdur ----------

    private static void start(MinecraftClient mc) {
        loadConfig();
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null || mc.interactionManager == null) return;
        if (p.getMainHandStack().getItem() instanceof SpawnEggItem) {
            showToast("Elinde spawn yumurtası var! Boş bir slot seç.");
            return;
        }
        findSpawners(mc);
        if (targets.isEmpty()) {
            showToast("Menzilde spawner bulunamadı");
            return;
        }
        idx = 0; round = 0; retries = 0; timer = 0; lastLeft = Integer.MAX_VALUE;
        state = State.OPEN;
        showToast("Bot başladı: " + targets.size() + " spawner · "
                + (findObsidian(mc) != null ? "obsidyen bulundu" : "obsidyen YOK"));
    }

    private static void stop(MinecraftClient mc, String msg) {
        state = State.IDLE;
        status = "";
        if (mc.player != null && mc.currentScreen instanceof GenericContainerScreen) mc.player.closeHandledScreen();
        showToast(msg);
    }

    // ---------- ana döngü ----------

    private static void tick(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null || mc.interactionManager == null) {
            state = State.IDLE;
            return;
        }
        switch (state) {
            case OPEN -> {
                if (timer > 0) { timer--; return; }
                if (idx >= targets.size()) {
                    state = State.WAIT;
                    timer = intervalMin * 60 * 20;
                    return;
                }
                if (mc.currentScreen != null) p.closeHandledScreen();
                status = "Spawner " + (idx + 1) + "/" + targets.size();
                menuClicks = 0;
                menuCooldown = 0;
                lookAt(p, Vec3d.ofCenter(targets.get(idx)));
                timer = t(3, 1);
                state = State.INTERACT;
            }
            case INTERACT -> {
                if (--timer > 0) return;
                BlockPos pos = targets.get(idx);
                Vec3d c = Vec3d.ofCenter(pos);
                Vec3d eye = p.getEyePos();
                Direction side = Direction.getFacing(eye.x - c.x, eye.y - c.y, eye.z - c.z);
                Vec3d hitPos = c.add(Vec3d.of(side.getVector()).multiply(0.5));
                mc.interactionManager.interactBlock(p, Hand.MAIN_HAND, new BlockHitResult(hitPos, side, pos, false));
                timer = 40;
                state = State.OPEN_WAIT;
            }
            case OPEN_WAIT -> {
                if (menuCooldown > 0) menuCooldown--;
                if (mc.currentScreen instanceof GenericContainerScreen gs) {
                    if (gs.getScreenHandler().getRows() == 6) {      // SPAWNER DEPOSU
                        state = State.COLLECT;
                        timer = t(6, 2);
                        return;
                    }
                    if (menuCooldown == 0) {                          // SPAWNER YÖNETİMİ (ara menü)
                        state = State.MENU;
                        timer = t(6, 2);
                        return;
                    }
                }
                if (--timer <= 0) {
                    if (++retries >= 3) { retries = 0; idx++; round = 0; lastLeft = Integer.MAX_VALUE; }
                    state = State.OPEN;
                }
            }
            case MENU -> {
                if (--timer > 0) return;
                if (!(mc.currentScreen instanceof GenericContainerScreen gs)) {
                    timer = 40;
                    state = State.OPEN_WAIT;
                    return;
                }
                if (++menuClicks > 2) {   // sandık bulunamadı / açılmadı, bu spawnerı atla
                    menuClicks = 0; idx++; round = 0; lastLeft = Integer.MAX_VALUE;
                    state = State.OPEN;
                    return;
                }
                var h = gs.getScreenHandler();
                int slot = 10;            // yedek: 2. satır, 2. kutu
                int total = h.getRows() * 9;
                for (int i = 0; i < total; i++) {
                    if (h.getSlot(i).getStack().isOf(Items.CHEST)) { slot = i; break; }
                }
                mc.interactionManager.clickSlot(h.syncId, slot, 0, SlotActionType.PICKUP, p);
                menuCooldown = t(10, 4);
                timer = 40;
                state = State.OPEN_WAIT;
            }
            case COLLECT -> {
                if (--timer > 0) return;
                if (!(mc.currentScreen instanceof GenericContainerScreen gs)) { state = State.OPEN; return; }
                var h = gs.getScreenHandler();
                int slot = 49; // yedek: alt sıra 5. kutu
                for (int i = 45; i <= 53; i++) {
                    ItemStack st = h.getSlot(i).getStack();
                    if (!st.isEmpty() && norm(st.getName().getString()).contains("hepsini topla")) { slot = i; break; }
                }
                mc.interactionManager.clickSlot(h.syncId, slot, 0, SlotActionType.PICKUP, p);
                timer = t(12, 5);
                state = State.COLLECT_WAIT;
            }
            case COLLECT_WAIT -> {
                if (--timer > 0) return;
                left = 0;
                if (mc.currentScreen instanceof GenericContainerScreen gs) {
                    for (int i = 0; i < 45; i++) if (!gs.getScreenHandler().getSlot(i).getStack().isEmpty()) left++;
                }
                p.closeHandledScreen();
                aim = findObsidian(mc);
                round++;
                timer = t(6, 2);
                state = State.DROP;
            }
            case DROP -> {
                if (--timer > 0) return;
                if (aim != null) lookAt(p, aim);
                else if (dropTarget != null) lookAt(p, dropTarget);
                else p.setPitch(35f);
                int slot = findDropSlot(p);
                if (slot >= 0) {
                    mc.interactionManager.clickSlot(p.playerScreenHandler.syncId, slot, 1, SlotActionType.THROW, p);
                    timer = t(3, 1);
                    return;
                }
                if (left > 0 && left < lastLeft && round < 30) {
                    lastLeft = left;            // depo azalıyor, aynı spawnerı tekrar aç
                } else {
                    idx++; round = 0; retries = 0; lastLeft = Integer.MAX_VALUE;
                }
                timer = t(10, 2);
                state = State.OPEN;
            }
            case WAIT -> {
                status = "Bekliyor";
                if (--timer <= 0) {
                    findSpawners(mc);
                    idx = 0; round = 0; retries = 0; lastLeft = Integer.MAX_VALUE;
                    state = targets.isEmpty() ? State.IDLE : State.OPEN;
                }
            }
            default -> { }
        }
    }

    // ---------- yardımcılar ----------

    private static int findDropSlot(ClientPlayerEntity p) {
        for (int i = 9; i <= 44; i++) {
            ItemStack st = p.playerScreenHandler.getSlot(i).getStack();
            if (!st.isEmpty() && dropItems.contains(Registries.ITEM.getId(st.getItem()).getPath())) return i;
        }
        return -1;
    }

    private static void findSpawners(MinecraftClient mc) {
        targets.clear();
        ClientPlayerEntity p = mc.player;
        BlockPos base = p.getBlockPos();
        Vec3d eye = p.getEyePos();
        for (int dx = -5; dx <= 5; dx++)
            for (int dy = -5; dy <= 5; dy++)
                for (int dz = -5; dz <= 5; dz++) {
                    BlockPos pos = base.add(dx, dy, dz);
                    if (mc.world.getBlockState(pos).isOf(Blocks.SPAWNER)
                            && eye.distanceTo(Vec3d.ofCenter(pos)) <= 4.5) {
                        targets.add(pos.toImmutable());
                    }
                }
        targets.sort(Comparator.comparingInt(BlockPos::getX)
                .thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getZ));
    }

    private static int t(int base, int min) {
        return Math.max(min, base / speed);
    }

    /** Etraftaki en yakın obsidyen bloğunun üst yüzeyini döndürür, yoksa null. */
    private static Vec3d findObsidian(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        BlockPos base = p.getBlockPos();
        Vec3d eye = p.getEyePos();
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (int dx = -OBS_RANGE; dx <= OBS_RANGE; dx++)
            for (int dy = -OBS_RANGE; dy <= OBS_RANGE; dy++)
                for (int dz = -OBS_RANGE; dz <= OBS_RANGE; dz++) {
                    BlockPos pos = base.add(dx, dy, dz);
                    if (!mc.world.getBlockState(pos).isOf(Blocks.OBSIDIAN)) continue;
                    double d = eye.squaredDistanceTo(Vec3d.ofCenter(pos));
                    if (d < bd) {
                        bd = d;
                        best = pos.toImmutable();
                    }
                }
        return best == null ? null : Vec3d.ofCenter(best).add(0, 0.5, 0);
    }

    private static void lookAt(ClientPlayerEntity p, Vec3d t) {
        Vec3d eye = p.getEyePos();
        double dx = t.x - eye.x, dy = t.y - eye.y, dz = t.z - eye.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        p.setYaw((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
        p.setPitch((float) -Math.toDegrees(Math.atan2(dy, h)));
    }

    private static String norm(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT).replace('ı', 'i');
    }

    private static void loadConfig() {
        try {
            Path cfg = FabricLoader.getInstance().getConfigDir().resolve("golembot.txt");
            if (!Files.exists(cfg)) {
                Files.writeString(cfg, """
                        # Demir Golem Botu ayarları
                        # Atılacak itemler (virgülle ayır, küçük harf, kimlik adı)
                        drop=iron_ingot
                        # Kaç dakikada bir tüm spawnerları boşaltsın
                        interval=10
                        # İsteğe bağlı: itemlerin atılacağı nokta (x,y,z). Boşsa hafif aşağı bakıp atar.
                        droptarget=
                        """);
            }
            for (String line : Files.readAllLines(cfg)) {
                line = line.trim();
                if (line.startsWith("#") || !line.contains("=")) continue;
                String k = line.substring(0, line.indexOf('=')).trim().toLowerCase(Locale.ROOT);
                String v = line.substring(line.indexOf('=') + 1).trim();
                switch (k) {
                    case "drop" -> {
                        Set<String> s = new HashSet<>();
                        for (String x : v.split(",")) if (!x.isBlank()) s.add(x.trim().toLowerCase(Locale.ROOT));
                        if (!s.isEmpty()) dropItems = s;
                    }
                    case "interval" -> {
                        try { intervalMin = Math.max(1, Integer.parseInt(v)); } catch (NumberFormatException ignored) { }
                    }
                    case "droptarget" -> {
                        dropTarget = null;
                        String[] a = v.split(",");
                        if (a.length == 3) {
                            try {
                                dropTarget = new Vec3d(Double.parseDouble(a[0].trim()) + 0.5,
                                        Double.parseDouble(a[1].trim()) + 0.5, Double.parseDouble(a[2].trim()) + 0.5);
                            } catch (NumberFormatException ignored) { }
                        }
                    }
                    default -> { }
                }
            }
        } catch (IOException ignored) {
        }
    }

    // ---------- ekran yazısı (sohbete yazılmaz) ----------

    private static void showToast(String msg) {
        toast = msg;
        toastUntil = System.currentTimeMillis() + 2500;
    }

    private static void render(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (toast != null && System.currentTimeMillis() < toastUntil) {
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(toast), 10, 20, 0xFFFFFFFF);
        }
        if (state != State.IDLE && !status.isEmpty()) {
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal("Golem botu · " + status + " · " + speed + "x"), 10, 32, 0xFF46C27A);
        }
    }
}
