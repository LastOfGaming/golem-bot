package tr.bjyardim;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.Vec3d;

import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Blackjack masasındaki kart yazılarını okuyup temel stratejiye göre öneri gösterir.
 * F10 ile tam otomatik oynar: koltuğa oturur, /bj <miktar> yazar, menüdeki kararları verir, kayıp limitinde durur.
 */
public class BjYardim implements ClientModInitializer {
    // 2-10, J, Q, K, A ve ardından bir kupa/maça/karo/sinek sembolü
    private static final Pattern CARD = Pattern.compile("(10|[2-9]|[AJQKajqk])\\s?[♠♣♥♦♤♧♡♢]");

    private static volatile Strategy.Advice current = null;
    private static boolean enabled = true;
    private static String dealerName = "nina";

    private static KeyBinding toggleKey;
    private static KeyBinding debugKey;
    private static KeyBinding autoKey;

    // otomatik oyun (sadece kararları oynar; bahsi ve oturmayı sen yaparsın)
    private static boolean autoPlay = false;
    private static int autoDelay = 20;     // karar öncesi bekleme (tick, 20 = 1 sn)
    private static int maxHands = 100;     // el limiti
    private static int handsPlayed = 0;
    private static volatile String handSig = "";
    private static String lastSeenSig = "", clickedSig = "";
    private static int stable = 0, clickWait = 0, tries = 0;
    private static String toast = null;
    private static long toastUntil = 0;

    // tam otomatik: koltuğa otur, /bj <miktar> yaz, elleri oyna, kayıp limitinde dur
    private static boolean sitBet = true;       // oturma ve bahis yazma (false: sadece menü kararları)
    private static long baseBet = 10_000;       // en düşük bahis ve yuvarlama adımı
    private static long bankroll = 0;           // başlangıç paran (0 = bilinmiyor, hep baseBet oyna)
    private static double betPct = 20.0;        // ana bahis = paranın yüzde kaçı (1m -> 200k)
    private static double stopPct = 50.0;       // kayıp limiti paranın en fazla yüzde kaçı (bankroll biliniyorsa)
    private static long sessionBase = 10_000;   // oturum başındaki ana bahis (kayıp limiti buna göre)
    private static long maxBet = 100_000_000;   // masa üst limiti
    private static boolean martingale = true;   // kayıptan sonra bahsi 2 katla (false: hep ana bahis)
    private static int stopMult = 50;           // kayıp limiti = stopMult x ana bahis
    private static double seatOffset = -1.0;    // "BOŞ KOLTUK" yazısının kaç blok altına bakıp tıklasın

    private static volatile int tickNo = 0;
    private static long net = 0, lastBet = 0;
    private static int streak = 0;
    private static boolean doubled = false;
    private static volatile boolean betPlaced = true;
    private static volatile int betOpenTick = -1, betDueTick = 0;
    private static volatile boolean resultPending = false;
    private static volatile char resultKind = 'l';
    private static volatile int resultTick = 0, lastResultTick = -1000;
    private static int pendingUse = 0, lastSitTry = -1000, noBtn = 0;
    private static String stopReason = "";
    private static final Pattern SIGNED = Pattern.compile("([+\\-−–])\\s?(\\d+(?:[.,]\\d+)?)\\s?([kKmM]?)");

    private static int tickCounter = 0;
    private static String roundKey = "";
    private static boolean roundOver = false;
    private static String doneKey = "";

    @Override
    public void onInitializeClient() {
        loadConfig();
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.bjyardim.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F8, "category.bjyardim"));
        debugKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.bjyardim.debug", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F7, "category.bjyardim"));

        autoKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.bjyardim.auto", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F10, "category.bjyardim"));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (autoKey.wasPressed()) {
                if (autoPlay) {
                    autoPlay = false;
                    stopReason = "";
                    showToast("Otomatik oyun: KAPALI");
                } else {
                    loadConfig();
                    autoPlay = true;
                    handsPlayed = 0; net = 0; streak = 0; lastBet = 0; doubled = false;
                    resultPending = false; betPlaced = true; betOpenTick = -1; stopReason = "";
                    sessionBase = curBase();
                    showToast("Otomatik oyun AÇIK · bahis " + fmtAmt(sessionBase) + " · kayıp limiti -"
                            + fmtAmt(stopLimit()) + (sitBet ? "" : " · sadece kararlar"), 4000);
                }
            }
            try {
                fullStep(mc);
                autoStep(mc);
            } catch (Exception ignored) {
            }
            while (toggleKey.wasPressed()) {
                enabled = !enabled;
                if (!enabled) current = null;
                showToast(enabled ? "Yardımcı: AÇIK" : "Yardımcı: KAPALI");
            }
            while (debugKey.wasPressed()) {
                dumpDebug(mc);
            }
            if (++tickCounter % 5 != 0) return;
            try {
                update(mc);
            } catch (Exception e) {
                current = null;
            }
        });

        HudRenderCallback.EVENT.register((ctx, tickCounter) -> render(ctx));

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            String s = norm(message.getString());
            if (s.contains("bahisler acik")) {
                betPlaced = false;
                betOpenTick = tickNo;
                betDueTick = tickNo + 20 + java.util.concurrent.ThreadLocalRandom.current().nextInt(20);
            }
            if (autoPlay && (s.contains("yetersiz") || s.contains("yeterli paran"))) {
                stopAuto("Bakiye yetersiz, durdu");
            }
            if (s.contains("kaybettin") || s.contains("kazandin") || s.contains("berabere")
                    || s.contains("battin") || s.contains("bustu")) {
                roundOver = true;
                doneKey = roundKey;
                if (tickNo - lastResultTick > 100) {           // aynı elin tekrar eden mesajlarını say(ma)
                    lastResultTick = tickNo;
                    resultKind = s.contains("kazandin") ? 'w' : s.contains("berabere") ? 'p' : 'l';
                    resultPending = true;
                    resultTick = tickNo;
                }
            }
        });
    }

    // ---------- okuma ----------

    private static String textOf(Entity e) {
        Text t;
        if (e instanceof DisplayEntity.TextDisplayEntity td) {
            t = td.getText();
        } else {
            t = e.getCustomName();
        }
        return t == null ? null : t.getString();
    }

    private static String norm(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(java.util.Locale.ROOT).replace('ı', 'i');
    }

    private static List<String> parseCards(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        Matcher m = CARD.matcher(text);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    private static List<String> cardsNear(Entity nameEnt, String nameText, List<Entity> ents) {
        List<String> own = parseCards(nameText);
        if (!own.isEmpty()) return own;
        Entity best = null;
        double bestD = 1e9;
        for (Entity e : ents) {
            if (e == nameEnt) continue;
            String t = textOf(e);
            if (t == null || parseCards(t).isEmpty()) continue;
            double dx = e.getX() - nameEnt.getX();
            double dz = e.getZ() - nameEnt.getZ();
            double dy = e.getY() - nameEnt.getY();
            if (Math.abs(dy) > 1.5) continue;
            double d = dx * dx + dz * dz;
            if (d < bestD) {
                bestD = d;
                best = e;
            }
        }
        if (best != null && bestD < 1.5) return parseCards(textOf(best));
        return List.of();
    }

    private static List<String> cardsOf(String who, List<Entity> ents) {
        for (Entity e : ents) {
            String t = textOf(e);
            if (t == null || !norm(t).contains(who)) continue;
            List<String> c = cardsNear(e, t, ents);
            if (!c.isEmpty()) return c;
        }
        return List.of();
    }

    private static void update(MinecraftClient mc) {
        if (!enabled || mc.world == null || mc.player == null) {
            current = null;
            return;
        }
        List<Entity> ents = mc.world.getOtherEntities(mc.player, mc.player.getBoundingBox().expand(20.0));
        String me = norm(mc.getSession().getUsername());

        List<String> mine = cardsOf(me, ents);
        List<String> dealer = cardsOf(dealerName, ents);
        if (mine.size() < 2 || dealer.isEmpty()) {
            current = null;
            return;
        }

        roundKey = mine.get(0) + mine.get(1) + "|" + dealer.get(0);
        if (roundOver && !roundKey.equals(doneKey)) roundOver = false;
        if (roundOver) {
            current = null;
            return;
        }

        List<Integer> hand = new ArrayList<>();
        for (String c : mine) hand.add(Strategy.value(c));
        current = Strategy.advise(hand, Strategy.value(dealer.get(0)));
        handSig = roundKey + "#" + mine.size();
    }

    // ---------- otomatik oyun ----------

    private static String[] keysOf(Strategy.Act act) {
        switch (act) {
            case HIT: return new String[]{"kart cek"};
            case STAND: return new String[]{"dur"};
            case DOUBLE: return new String[]{"katla"};
            default: return new String[]{"bol", "split"};
        }
    }

    private static int findButton(GenericContainerScreenHandler h, Strategy.Act act) {
        int total = h.getRows() * 9;
        for (int i = 0; i < total; i++) {
            ItemStack st = h.getSlot(i).getStack();
            if (st.isEmpty()) continue;
            String n = norm(st.getName().getString()).trim();
            for (String key : keysOf(act)) {
                if (n.equals(key) || n.startsWith(key + " ") || n.endsWith(" " + key)) return i;
            }
        }
        return -1;
    }

    private static void autoStep(MinecraftClient mc) {
        Strategy.Advice a = current;
        if (!autoPlay || !enabled || a == null || a.chain().isEmpty() || mc.player == null
                || mc.interactionManager == null || !(mc.currentScreen instanceof GenericContainerScreen gs)) {
            stable = 0;
            return;
        }
        String sig = handSig;
        if (!sig.equals(lastSeenSig)) {
            lastSeenSig = sig;
            stable = 0;
            tries = 0;
        }
        if (clickWait > 0) { clickWait--; return; }
        if (++stable < autoDelay) return;
        if (sig.equals(clickedSig) && tries >= 3) return; // aynı elde 3 denemeden sonra vazgeç, elle oyna

        GenericContainerScreenHandler h = gs.getScreenHandler();
        for (Strategy.Act act : a.chain()) {
            int slot = findButton(h, act);
            if (slot >= 0) {
                mc.interactionManager.clickSlot(h.syncId, slot, 0, SlotActionType.PICKUP, mc.player);
                if (act == Strategy.Act.DOUBLE) doubled = true;
                clickedSig = sig;
                tries++;
                clickWait = 40;
                stable = 0;
                noBtn = 0;
                return;
            }
        }
        if (++noBtn == 60) {          // tanımadığımız bir menü (ör. sigorta): içeriğini dosyaya yaz
            dumpMenu(gs);
            showToast("Menüde tanıdık buton yok, bjyardim-menu.txt dosyasına yazıldı", 5000);
        }
    }

    // ---------- tam otomatik: oturma, bahis, sonuç hesabı ----------

    private static void stopAuto(String why) {
        autoPlay = false;
        stopReason = why;
        showToast(why, 6000);
    }

    private static String fmtAmt(long v) {
        if (v != 0 && v % 1_000_000 == 0) return (v / 1_000_000) + "m";
        if (v != 0 && v % 1_000 == 0) return (v / 1_000) + "k";
        return Long.toString(v);
    }

    private static String fmtSigned(long v) {
        return (v > 0 ? "+" : v < 0 ? "-" : "") + fmtAmt(Math.abs(v));
    }

    private static long parseAmt(String v) {
        v = v.trim().toLowerCase(java.util.Locale.ROOT).replace(',', '.');
        double mult = 1;
        if (v.endsWith("k")) { mult = 1_000; v = v.substring(0, v.length() - 1); }
        else if (v.endsWith("m")) { mult = 1_000_000; v = v.substring(0, v.length() - 1); }
        return Math.round(Double.parseDouble(v.trim()) * mult);
    }

    /** Ana bahis: paran biliniyorsa (bankroll) güncel paranın yüzdesi, yoksa sabit baseBet. Hep baseBet'in katı. */
    private static long curBase() {
        if (bankroll <= 0) return baseBet;
        long cur = Math.max(0, bankroll + net);
        long b = (long) (cur * betPct / 100.0);
        b = Math.round(b / (double) baseBet) * baseBet;        // en yakın adıma yuvarla
        return Math.max(baseBet, Math.min(b, maxBet));
    }

    private static long stopLimit() {
        long lim = sessionBase * stopMult;
        if (bankroll > 0) lim = Math.min(lim, (long) (bankroll * stopPct / 100.0));   // parayı bitirmesin
        return lim;
    }

    /** Sıradaki bahis: ana bahis (kayıptan sonra 2 katı), masa limitine ve kalan kayıp hakkına göre kısılır. 0 = dur. */
    private static long nextBet() {
        long b = curBase();
        if (martingale) {
            for (int i = 0; i < streak && b < maxBet; i++) b *= 2;
        }
        b = Math.min(b, maxBet);
        long remaining = stopLimit() + net;                      // net negatifse azalır
        long cap = (remaining / 2 / baseBet) * baseBet;          // katlama durumuna kadar karşılasın
        if (cap < baseBet) return 0;
        return Math.min(b, cap);
    }

    private static void fullStep(MinecraftClient mc) {
        tickNo++;
        if (!autoPlay || mc.player == null || mc.world == null) {
            resultPending = false;
            return;
        }
        if (resultPending && tickNo - resultTick >= 10) {          // sonucu hesaba kat
            Long parsed = readResultAmount(mc);
            if (parsed != null || tickNo - resultTick >= 60) accountResult(parsed);
        }
        if (!autoPlay || !sitBet || mc.currentScreen != null) return;

        if (pendingUse > 0 && tickNo >= pendingUse) {
            pendingUse = 0;
            KeyBinding.onKeyPressed(InputUtil.fromTranslationKey(mc.options.useKey.getBoundKeyTranslationKey()));
            return;
        }
        List<Entity> ents = mc.world.getOtherEntities(mc.player, mc.player.getBoundingBox().expand(12.0));
        String me = norm(mc.getSession().getUsername());
        boolean seated = false;
        for (Entity e : ents) {
            String t = textOf(e);
            if (t != null && norm(t).contains(me)) { seated = true; break; }
        }
        if (!seated) {
            if (tickNo - lastSitTry >= 80) {
                lastSitTry = tickNo;
                trySit(mc, ents);
            }
            return;
        }
        if (!betPlaced && !resultPending && betOpenTick >= 0 && tickNo >= betDueTick && tickNo - betOpenTick < 260) {
            long bet = nextBet();
            if (bet <= 0) {
                stopAuto("Kayıp limiti doldu, durdu");
                return;
            }
            mc.player.networkHandler.sendChatCommand("bj " + fmtAmt(bet));
            betPlaced = true;
            lastBet = bet;
        }
    }

    private static void trySit(MinecraftClient mc, List<Entity> ents) {
        Entity best = null;
        double bd = 1e9;
        for (Entity e : ents) {
            String t = textOf(e);
            if (t == null || !norm(t).contains("bos koltuk")) continue;
            double d = e.squaredDistanceTo(mc.player);
            if (d < bd) { bd = d; best = e; }
        }
        if (best == null) {
            showToast("Boş koltuk bulunamadı", 3000);
            return;
        }
        Vec3d eye = mc.player.getEyePos();
        double dx = best.getX() - eye.x, dy = best.getY() + seatOffset - eye.y, dz = best.getZ() - eye.z;
        mc.player.setYaw((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
        mc.player.setPitch((float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
        pendingUse = tickNo + 3;
    }

    /** Oyuncu yazısındaki "+30K" / "-20K" gibi işaretli tutarı okur. */
    private static Long readResultAmount(MinecraftClient mc) {
        String me = norm(mc.getSession().getUsername());
        for (Entity e : mc.world.getOtherEntities(mc.player, mc.player.getBoundingBox().expand(12.0))) {
            String t = textOf(e);
            if (t == null || !norm(t).contains(me)) continue;
            Matcher m = SIGNED.matcher(t);
            if (m.find()) {
                try {
                    double v = Double.parseDouble(m.group(2).replace(',', '.'));
                    String u = m.group(3).toLowerCase(java.util.Locale.ROOT);
                    double mult = u.equals("k") ? 1e3 : u.equals("m") ? 1e6 : 1;
                    long amt = Math.round(v * mult);
                    return m.group(1).equals("+") ? amt : -amt;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return null;
    }

    private static void accountResult(Long parsed) {
        long delta;
        if (parsed != null) {
            delta = parsed;
        } else {                                   // yazıdan okunamadıysa tahmin et
            long b = lastBet > 0 ? lastBet : curBase();
            long m = doubled ? 2 : 1;
            delta = resultKind == 'w' ? b * m : resultKind == 'l' ? -b * m : 0;
        }
        resultPending = false;
        net += delta;
        handsPlayed++;
        if (delta > 0) streak = 0;
        else if (delta < 0) streak++;
        doubled = false;
        lastBet = 0;
        if (net <= -stopLimit()) stopAuto("Kayıp limiti doldu, durdu");
        else if (handsPlayed >= maxHands) stopAuto("El limiti doldu, durdu");
    }

    private static void dumpMenu(GenericContainerScreen gs) {
        try {
            StringBuilder sb = new StringBuilder("Menü: " + esc(gs.getTitle().getString()) + "\n");
            GenericContainerScreenHandler h = gs.getScreenHandler();
            for (int i = 0; i < h.getRows() * 9; i++) {
                ItemStack st = h.getSlot(i).getStack();
                if (!st.isEmpty()) sb.append(i).append(": ").append(esc(st.getName().getString())).append("\n");
            }
            Files.writeString(FabricLoader.getInstance().getConfigDir().resolve("bjyardim-menu.txt"), sb.toString());
        } catch (IOException ignored) {
        }
    }

    // ---------- ekran ----------

    private static void render(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (toast != null && System.currentTimeMillis() < toastUntil) {
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(toast), 10, 20, 0xFFFFFFFF);
        }
        if (autoPlay) {
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal("OTOMATİK · el " + handsPlayed + "/" + maxHands
                    + " · net " + fmtSigned(net) + " · sonraki bahis " + fmtAmt(nextBet())), 10, 8, 0xFFE5534B);
        } else if (!stopReason.isEmpty()) {
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(stopReason + " · net " + fmtSigned(net)), 10, 8, 0xFFE5534B);
        }
        Strategy.Advice a = current;
        if (a == null || !enabled) return;
        int x = 10, y = 36;
        int lines = 1 + 1 + (a.note().isEmpty() ? 0 : 1);
        int h = 12 * lines + 8;
        ctx.fill(x - 5, y - 5, x + 190, y - 5 + h + 4, 0xAA000000);

        int color = a.act() == null ? 0xFFFFFFFF : a.act().color;
        String title = a.act() == null ? a.why() : a.act().label;
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(title).formatted(Formatting.BOLD), x, y, color);
        int yy = y + 12;
        if (a.act() != null) {
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(a.why()), x, yy, 0xFFBBBBBB);
            yy += 12;
        }
        if (!a.note().isEmpty()) {
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(a.note()), x, yy, 0xFFE5B93C);
        }
    }

    // ---------- ayar, ekran mesajı, hata ayıklama (sohbete HİÇBİR ŞEY yazılmaz) ----------

    private static void loadConfig() {
        try {
            Path cfg = FabricLoader.getInstance().getConfigDir().resolve("bjyardim.txt");
            if (!Files.exists(cfg)) {
                Files.writeString(cfg, """
                        krupiye=nina
                        # Otomatik oyun: kararlar arası bekleme (tick, 20 = 1 saniye)
                        autodelay=20
                        # Otomatik oyun: en fazla kaç el oynasın
                        maxhands=100
                        # En düşük bahis ve yuvarlama adımı (k = bin, m = milyon). Hep tam sayı bahis yazılır.
                        bet=10k
                        # Başlangıç paran (bot bakiyeni okuyamaz, buraya yaz). 0 = bilinmiyor, hep en düşük bahsi oynar
                        bankroll=0
                        # Ana bahis paranın yüzde kaçı olsun (bankroll yazdıysan geçerli). 20 -> 1m paraya 200k
                        # Kayıp limiti bankroll'un en fazla yüzde kaçı olsun (stoploss ile küçük olan geçerli)
                        betpercent=20
                        stoppercent=50
                        # Masa üst limiti
                        maxbet=100m
                        # martingale: kayıptan sonra bahsi 2 katla, kazanınca ana bahse dön | flat: hep ana bahis
                        progression=martingale
                        # Kayıp limiti: ana bahsin kaç katı kaybedince dursun
                        stoploss=50
                        # true: koltuğa oturur ve /bj yazar | false: sadece menüdeki kararları oynar
                        sitbet=true
                        # BOŞ KOLTUK yazısının kaç blok altına bakıp sağ tık yapsın
                        seatoffset=-1.0
                        """);
            }
            boolean first = true;
            for (String line : Files.readAllLines(cfg)) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                if (line.contains("=")) {
                    String k = line.substring(0, line.indexOf('=')).trim().toLowerCase(java.util.Locale.ROOT);
                    String v = line.substring(line.indexOf('=') + 1).trim();
                    try {
                        switch (k) {
                            case "krupiye" -> dealerName = norm(v);
                            case "autodelay" -> autoDelay = Math.max(5, Integer.parseInt(v));
                            case "maxhands" -> maxHands = Math.max(1, Integer.parseInt(v));
                            case "bet" -> baseBet = Math.max(1000, parseAmt(v));
                            case "bankroll" -> bankroll = Math.max(0, parseAmt(v));
                            case "stoppercent" -> stopPct = Math.max(1, Math.min(100, Double.parseDouble(v.replace(',', '.'))));
                            case "betpercent" -> betPct = Math.max(0.1, Double.parseDouble(v.replace(',', '.')));
                            case "maxbet" -> maxBet = Math.max(1000, parseAmt(v));
                            case "progression" -> martingale = v.equalsIgnoreCase("martingale");
                            case "stoploss" -> stopMult = Math.max(1, Integer.parseInt(v));
                            case "sitbet" -> sitBet = Boolean.parseBoolean(v);
                            case "seatoffset" -> seatOffset = Double.parseDouble(v.replace(',', '.'));
                            default -> { }
                        }
                    } catch (NumberFormatException ignored) {
                    }
                } else if (first) {
                    dealerName = norm(line); // eski biçim: ilk satır krupiye adı
                    first = false;
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static void showToast(String msg) {
        showToast(msg, 2000);
    }

    private static void showToast(String msg, long ms) {
        toast = msg;
        toastUntil = System.currentTimeMillis() + ms;
    }

    private static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c >= 32 && c < 127) b.append(c);
            else b.append(String.format("\\u%04X", (int) c));
        }
        return b.toString();
    }

    private static void dumpDebug(MinecraftClient mc) {
        if (mc.world == null || mc.player == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("Ben: ").append(mc.getSession().getUsername()).append(" | Krupiye: ").append(dealerName).append("\n");
        List<Entity> ents = mc.world.getOtherEntities(mc.player, mc.player.getBoundingBox().expand(20.0));
        int n = 0;
        for (Entity e : ents) {
            String t = textOf(e);
            if (t == null || t.isBlank()) continue;
            n++;
            sb.append(String.format("[%s %.1f,%.1f,%.1f] %s%n", e.getClass().getSimpleName(),
                    e.getX(), e.getY(), e.getZ(), esc(t.replace("\n", "\\n"))));
        }
        sb.append("--- Yazısı olmayan varlıklar (10 blok içinde) ---\n");
        int k = 0;
        for (Entity e : mc.world.getOtherEntities(mc.player, mc.player.getBoundingBox().expand(10.0))) {
            String t = textOf(e);
            if (t != null && !t.isBlank()) continue;
            if (k++ >= 40) break;
            sb.append(String.format("[%s %.1f,%.1f,%.1f]%n", e.getClass().getSimpleName(), e.getX(), e.getY(), e.getZ()));
        }
        try {
            Path out = FabricLoader.getInstance().getConfigDir().resolve("bjyardim-debug.txt");
            Files.writeString(out, sb.toString());
            showToast("Debug dosyaya yazıldı (" + n + " yazı)");
        } catch (IOException e) {
            showToast("Debug yazılamadı");
        }
    }
}
