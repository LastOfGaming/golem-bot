package tr.capabot;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Menzildeki toprak ve iri taneli toprak bloklarını çapalar (iri taneli toprak iki kez),
 * çevrede çapalanacak blok kalmayınca durur ve elindeki çapayı yere bırakır.
 * Yürümez, olduğu yerde durur. Sohbete hiçbir şey yazmaz.
 */
public class CapaBot implements ClientModInitializer {
    private static final double REACH = 4.4;

    private static KeyBinding toggleKey;
    private static KeyBinding speedKey;
    private static int speed = 1;           // 1x, 2x, 3x
    private static boolean running = false;

    // config/capabot.txt
    private static int delay = 3;           // iki çapalama arası bekleme (tick)
    private static boolean hoeGrass = false; // çim bloklarını da çapala
    private static int radius = 5;          // tarama yarıçapı (en fazla 5)
    private static boolean walkEnabled = true; // menzil dışına yürü
    private static int searchRadius = 24;   // yürüyerek toprak arama yarıçapı

    // sıralı (yılan) mod
    private static boolean snake = true;        // satır satır çapala
    private static boolean sideRight = true;    // şeritler sağa doğru ilerlesin
    private static boolean snakeActive = false;
    private static int cornerPhase = 2;         // 0: geri, 1: yan (köşeye git), 2: bitti
    private static Direction rowDir = Direction.NORTH, sideDir = Direction.EAST;
    private static final int LANE_STEP = 3;     // şeritte her seferinde ilerleme (blok)
    private static final int LANE_GAP = 6;      // şeritler arası mesafe (blok)

    // yürüme durumu
    private static boolean walking = false;
    private static List<BlockPos> path = new ArrayList<>();
    private static int pi = 0, walkTicks = 0;
    private static double startY = 0;
    private static final Direction[] HORIZ = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

    private static int tickNo = 0, cooldown = 0, idleTicks = 0, phase = 0;
    private static int done = 0, remaining = 0;
    private static BlockPos aimPos = null;
    private static final Map<BlockPos, Integer> lastClick = new HashMap<>();
    private static final Map<BlockPos, Integer> attempts = new HashMap<>();

    private static String toast = null;
    private static long toastUntil = 0;

    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.capabot.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F4, "category.capabot"));

        speedKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.capabot.speed", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F12, "category.capabot"));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            tickNo++;
            while (speedKey.wasPressed()) {
                speed = speed % 3 + 1;
                showToast("Hız: " + speed + "x");
            }
            while (toggleKey.wasPressed()) {
                if (running) stop("Bot durdu");
                else start(mc);
            }
            if (!running) return;
            try {
                step(mc);
            } catch (Exception e) {
                stop("Hata: " + e.getClass().getSimpleName());
            }
        });

        HudRenderCallback.EVENT.register((ctx, tc) -> render(ctx));
    }

    // ---------- başlat / durdur ----------

    private static void start(MinecraftClient mc) {
        loadConfig();
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null || mc.interactionManager == null) return;
        if (!selectHoe(p)) {
            showToast("Hotbar'da çapa yok!");
            return;
        }
        lastClick.clear();
        attempts.clear();
        cooldown = 0; idleTicks = 0; phase = 0; done = 0; remaining = 0; aimPos = null;
        walking = false; startY = p.getY();
        snakeActive = snake && walkEnabled;
        rowDir = p.getHorizontalFacing();
        sideDir = sideRight ? rowDir.rotateYClockwise() : rowDir.rotateYCounterclockwise();
        cornerPhase = snakeActive ? 0 : 2;
        running = true;
        showToast(snakeActive ? "Çapa botu başladı (sıralı mod, köşeye gidiyor)" : "Çapa botu başladı");
    }

    private static void stop(String msg) {
        running = false;
        walking = false;
        releaseKeys(MinecraftClient.getInstance());
        showToast(msg);
    }

    private static void finish(MinecraftClient mc) {
        running = false;
        walking = false;
        releaseKeys(mc);
        ClientPlayerEntity p = mc.player;
        if (p != null && isHoe(p.getMainHandStack())) {
            p.dropSelectedItem(true);        // çapayı yere bırak
        }
        showToast("Bitti: " + done + " çapalama · çapa bırakıldı");
    }

    // ---------- ana döngü ----------

    private static void step(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null || mc.interactionManager == null) {
            running = false;
            return;
        }
        if (mc.currentScreen != null) {       // bir menü açıkken bekle
            releaseKeys(mc);
            return;
        }

        ItemStack hand = p.getMainHandStack();
        if (!isHoe(hand)) {
            if (!selectHoe(p)) {
                stop("Çapa kalmadı, durdu");
                return;
            }
            hand = p.getMainHandStack();
        }
        if (hand.isDamageable() && hand.getMaxDamage() - hand.getDamage() <= 2) {   // kırılmaz çapada atlanır
            stop("Çapa kırılmak üzere, durdu");
            return;
        }
        if (walking) {
            walkStep(mc);
            return;
        }
        if (cooldown > 0) {
            cooldown--;
            return;
        }

        if (phase == 0) {                       // hedef seç ve ona dön
            if (snakeActive && cornerPhase < 2) {  // önce alanın köşesine git
                cornerStep(mc, p);
                return;
            }
            BlockPos t = findTarget(mc);
            if (t == null) {
                if (remaining > 0) return;           // sunucu cevabını bekleyen bloklar var
                if (snakeActive) {
                    if (snakeMove(mc, p)) return;    // şeritte ilerle ya da bir sonraki şeride geç
                    snakeActive = false;             // şeritler bitti, kalanları ara
                    idleTicks = 0;
                    return;
                }
                if (walkEnabled && (idleTicks == 0 || idleTicks == 12)) {
                    List<BlockPos> pa = planPath(mc, startCell(p));
                    if (pa != null && !pa.isEmpty()) {
                        path = pa; pi = 0; walkTicks = 0; walking = true; idleTicks = 0;
                        return;
                    }
                }
                if (++idleTicks >= 25) finish(mc); // çevrede (ulaşılabilir) toprak kalmadı
                return;
            }
            idleTicks = 0;
            aimPos = t;
            lookAt(p, Vec3d.ofCenter(t).add(0, 0.5, 0));
            phase = 1;
            return;
        }

        phase = 0;                              // çapala
        BlockPos t = aimPos;
        if (t == null || !hoeable(mc, t)) return;
        Vec3d hit = Vec3d.ofCenter(t).add(0, 0.5, 0);
        mc.interactionManager.interactBlock(p, Hand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, t, false));
        lastClick.put(t, tickNo);
        attempts.merge(t, 1, Integer::sum);
        done++;
        cooldown = Math.max(0, delay / speed);
    }

    // ---------- yardımcılar ----------

    private static boolean isHoe(ItemStack st) {
        return !st.isEmpty() && st.isIn(ItemTags.HOES);
    }

    private static boolean selectHoe(ClientPlayerEntity p) {
        if (isHoe(p.getMainHandStack())) return true;
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            if (isHoe(inv.getStack(i))) {
                inv.setSelectedSlot(i);
                return true;
            }
        }
        return false;
    }

    /** Toprak veya iri taneli toprak (isteğe bağlı çim) ve üstü boş. */
    private static boolean hoeable(MinecraftClient mc, BlockPos pos) {
        BlockState s = mc.world.getBlockState(pos);
        boolean ok = s.isOf(Blocks.DIRT) || s.isOf(Blocks.COARSE_DIRT) || (hoeGrass && s.isOf(Blocks.GRASS_BLOCK));
        return ok && mc.world.getBlockState(pos.up()).isAir();
    }

    private static BlockPos findTarget(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        Vec3d eye = p.getEyePos();
        BlockPos base = startCell(p);
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        int count = 0;
        int r = Math.min(5, Math.max(1, radius));
        for (int dx = -r; dx <= r; dx++)
            for (int dy = -r; dy <= r; dy++)
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = base.add(dx, dy, dz);
                    if (!hoeable(mc, pos)) continue;
                    double d = eye.squaredDistanceTo(Vec3d.ofCenter(pos).add(0, 0.5, 0));
                    if (d > REACH * REACH) continue;
                    if (attempts.getOrDefault(pos, 0) >= 10) continue;   // çapalanamayan blok
                    count++;
                    Integer lc = lastClick.get(pos);
                    if (lc != null && tickNo - lc < Math.max(3, 8 / speed)) continue;           // sunucu cevabını bekle
                    if (d < bd) {
                        bd = d;
                        best = pos.toImmutable();
                    }
                }
        remaining = count;
        return best;
    }

    // ---------- yürüme (boşluğa düşmemesi için güvenlik kuralları) ----------

    /** Oyuncunun ayak hücresi (tarım toprağında 1/16 blok gömülü durduğu için +0.1). */
    private static BlockPos startCell(ClientPlayerEntity p) {
        return BlockPos.ofFloored(p.getX(), p.getY() + 0.1, p.getZ());
    }

    /** Altında sağlam, kaygan olmayan zemin var, kendisi ve üstü boş, tehlikeli blok yok. */
    private static boolean walkable(MinecraftClient mc, BlockPos feet) {
        BlockPos floor = feet.down();
        BlockState fs = mc.world.getBlockState(floor);
        VoxelShape sh = fs.getCollisionShape(mc.world, floor);
        if (sh.isEmpty()) return false;
        double top = sh.getMax(Direction.Axis.Y);
        if (top < 0.9 || top > 1.0) return false;
        if (fs.getBlock().getSlipperiness() > 0.61f) return false;   // buz üstünde kayıp düşebilir
        if (!fs.getFluidState().isEmpty()) return false;
        if (fs.isOf(Blocks.MAGMA_BLOCK) || fs.isOf(Blocks.CAMPFIRE) || fs.isOf(Blocks.SOUL_CAMPFIRE)) return false;
        for (int i = 0; i < 2; i++) {
            BlockPos b = feet.up(i);
            BlockState bs = mc.world.getBlockState(b);
            if (!bs.getCollisionShape(mc.world, b).isEmpty()) return false;
            if (!bs.getFluidState().isEmpty()) return false;
            if (bs.isOf(Blocks.FIRE) || bs.isOf(Blocks.SOUL_FIRE) || bs.isOf(Blocks.SWEET_BERRY_BUSH)
                    || bs.isOf(Blocks.COBWEB) || bs.isOf(Blocks.POWDER_SNOW)) return false;
        }
        return true;
    }

    /** Hücrenin yanında boşluk (zemin yok) varsa true: orada çömelerek yürürüz. */
    private static boolean hasDrop(MinecraftClient mc, BlockPos cell) {
        for (Direction d : HORIZ) {
            BlockPos f = cell.offset(d).down();
            if (mc.world.getBlockState(f).getCollisionShape(mc.world, f).isEmpty()) return true;
        }
        return false;
    }

    /** Aynı seviyede, sadece sağlam zeminli hücrelerden geçen en kısa yol (BFS). */
    private static List<BlockPos> planPath(MinecraftClient mc, BlockPos start) {
        if (!walkable(mc, start)) return null;
        int R = Math.max(5, Math.min(40, searchRadius));
        List<Vec3d> goals = new ArrayList<>();
        for (int dx = -R; dx <= R; dx++)
            for (int dz = -R; dz <= R; dz++)
                for (int dy = -3; dy <= 1; dy++) {
                    BlockPos pos = start.add(dx, dy, dz);
                    if (!hoeable(mc, pos) || attempts.getOrDefault(pos, 0) >= 10) continue;
                    goals.add(Vec3d.ofCenter(pos).add(0, 0.5, 0));
                }
        if (goals.isEmpty()) return null;

        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        Map<BlockPos, BlockPos> parent = new HashMap<>();
        q.add(start);
        parent.put(start, start);
        while (!q.isEmpty()) {
            BlockPos c = q.poll();
            Vec3d eye = new Vec3d(c.getX() + 0.5, c.getY() + 1.62, c.getZ() + 0.5);
            for (Vec3d g : goals) {
                if (eye.squaredDistanceTo(g) <= 16.0) {      // 4 blok içinde toprak var
                    List<BlockPos> out = new ArrayList<>();
                    BlockPos cur = c;
                    while (!cur.equals(start)) {
                        out.add(cur);
                        cur = parent.get(cur);
                    }
                    Collections.reverse(out);
                    return out;
                }
            }
            for (Direction d : HORIZ) {
                BlockPos n = c.offset(d);
                if (parent.containsKey(n)) continue;
                if (Math.abs(n.getX() - start.getX()) > R || Math.abs(n.getZ() - start.getZ()) > R) continue;
                if (!walkable(mc, n)) continue;
                parent.put(n, c);
                q.add(n);
            }
        }
        return null;
    }

    // ---------- sıralı (yılan) çapalama ----------

    private static boolean hoeableAhead(MinecraftClient mc, BlockPos cur, Direction dir) {
        Direction lat = dir.rotateYClockwise();
        for (int a = 1; a <= 10; a++)
            for (int l = -4; l <= 4; l++)
                for (int dy = -3; dy <= 1; dy++) {
                    BlockPos pos = cur.offset(dir, a).offset(lat, l).up(dy);
                    if (hoeable(mc, pos) && attempts.getOrDefault(pos, 0) < 10) return true;
                }
        return false;
    }

    private static List<BlockPos> straight(MinecraftClient mc, BlockPos start, Direction dir, int n) {
        List<BlockPos> out = new ArrayList<>();
        BlockPos c = start;
        for (int i = 0; i < n; i++) {
            c = c.offset(dir);
            if (!walkable(mc, c)) break;
            out.add(c);
        }
        return out;
    }

    private static void beginWalk(List<BlockPos> seg) {
        path = seg;
        pi = 0;
        walkTicks = 0;
        walking = true;
        idleTicks = 0;
    }

    /** Alanın köşesine git: önce şeridin başına (geri), sonra yan tarafın başına. */
    private static void cornerStep(MinecraftClient mc, ClientPlayerEntity p) {
        BlockPos cur = startCell(p);
        Direction d = cornerPhase == 0 ? rowDir.getOpposite() : sideDir.getOpposite();
        if (hoeableAhead(mc, cur, d)) {
            List<BlockPos> seg = straight(mc, cur, d, 8);
            if (!seg.isEmpty()) {
                beginWalk(seg);
                return;
            }
        }
        cornerPhase++;
    }

    /** Şeritte ilerle; şerit bitince yan tarafa kay ve yönü çevir. Yapacak yer kalmadıysa false. */
    private static boolean snakeMove(MinecraftClient mc, ClientPlayerEntity p) {
        BlockPos cur = startCell(p);
        if (hoeableAhead(mc, cur, rowDir)) {
            List<BlockPos> seg = straight(mc, cur, rowDir, LANE_STEP);
            if (!seg.isEmpty()) {
                beginWalk(seg);
                return true;
            }
        }
        if (hoeableAhead(mc, cur, sideDir)) {
            List<BlockPos> seg = straight(mc, cur, sideDir, LANE_GAP);
            if (!seg.isEmpty()) {
                rowDir = rowDir.getOpposite();
                beginWalk(seg);
                return true;
            }
        }
        return false;
    }

    private static void walkStep(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p.getY() < startY - 1.2) {                    // düşüş algılandı
            stop("Düştü! Bot durdu");
            return;
        }
        if (++walkTicks > 400 || pi >= path.size()) {
            endWalk(mc);
            return;
        }
        BlockPos cell = path.get(pi);
        if (!walkable(mc, cell)) {                        // dünya değişti, yeniden planla
            endWalk(mc);
            return;
        }
        double tx = cell.getX() + 0.5, tz = cell.getZ() + 0.5;
        double dx = tx - p.getX(), dz = tz - p.getZ();
        if (Math.sqrt(dx * dx + dz * dz) < 0.25) {
            pi++;
            if (pi >= path.size()) endWalk(mc);
            return;
        }
        p.setYaw((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
        mc.options.forwardKey.setPressed(true);
        mc.options.sneakKey.setPressed(hasDrop(mc, cell) || hasDrop(mc, startCell(p)));
    }

    private static void endWalk(MinecraftClient mc) {
        walking = false;
        phase = 0;
        idleTicks = 0;
        cooldown = 5;
        releaseKeys(mc);
    }

    private static void releaseKeys(MinecraftClient mc) {
        if (mc == null || mc.options == null) return;
        mc.options.forwardKey.setPressed(false);
        mc.options.sneakKey.setPressed(false);
    }

    private static void lookAt(ClientPlayerEntity p, Vec3d t) {
        Vec3d eye = p.getEyePos();
        double dx = t.x - eye.x, dy = t.y - eye.y, dz = t.z - eye.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        p.setYaw((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
        p.setPitch((float) -Math.toDegrees(Math.atan2(dy, h)));
    }

    private static void loadConfig() {
        try {
            Path cfg = FabricLoader.getInstance().getConfigDir().resolve("capabot.txt");
            if (!Files.exists(cfg)) {
                Files.writeString(cfg, """
                        # Çapa Botu ayarları
                        # İki çapalama arası bekleme (tick, 20 = 1 saniye). Küçük = hızlı ama riskli
                        delay=3
                        # Çim bloklarını da çapala (true/false)
                        grass=false
                        # Tarama yarıçapı (en fazla 5)
                        radius=5
                        # Sıralı (yılan gibi satır satır) çapalama. Alanın içinde, bakış yönün şerit yönü olur
                        snake=true
                        # Şeritler sağa mı (true) sola mı (false) ilerlesin
                        right=true
                        # Menzil dışındaki toprağa yürüsün mü (true/false)
                        walk=true
                        # Yürüyerek toprak arama yarıçapı (blok, 5-40)
                        searchradius=24
                        """);
            }
            for (String line : Files.readAllLines(cfg)) {
                line = line.trim();
                if (line.startsWith("#") || !line.contains("=")) continue;
                String k = line.substring(0, line.indexOf('=')).trim().toLowerCase(Locale.ROOT);
                String v = line.substring(line.indexOf('=') + 1).trim();
                try {
                    switch (k) {
                        case "delay" -> delay = Math.max(1, Integer.parseInt(v));
                        case "grass" -> hoeGrass = Boolean.parseBoolean(v);
                        case "radius" -> radius = Math.max(1, Math.min(5, Integer.parseInt(v)));
                        case "walk" -> walkEnabled = Boolean.parseBoolean(v);
                        case "snake" -> snake = Boolean.parseBoolean(v);
                        case "right" -> sideRight = Boolean.parseBoolean(v);
                        case "searchradius" -> searchRadius = Math.max(5, Math.min(40, Integer.parseInt(v)));
                        default -> { }
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (IOException ignored) {
        }
    }

    // ---------- ekran yazısı (sohbete yazılmaz) ----------

    private static void showToast(String msg) {
        toast = msg;
        toastUntil = System.currentTimeMillis() + 3000;
    }

    private static void render(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (toast != null && System.currentTimeMillis() < toastUntil) {
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(toast), 10, 20, 0xFFFFFFFF);
        }
        if (running) {
            ctx.drawTextWithShadow(mc.textRenderer,
                    Text.literal("Çapa botu · " + speed + "x · yapılan " + done + " · kalan " + remaining + (snakeActive ? " · sıralı" : "") + (walking ? " · yürüyor" : "")), 10, 32, 0xFF46C27A);
        }
    }
}
