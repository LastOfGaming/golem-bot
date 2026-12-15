package tr.bjyardim;

import java.util.ArrayList;
import java.util.List;

/** 6 desteli, krupiye yumuşak 17'de durur, split sonrası double açık, temel strateji. */
public final class Strategy {
    private Strategy() {}

    public enum Act {
        HIT("KART ÇEK", 0xFFE5B93C),
        STAND("DUR", 0xFFE5534B),
        DOUBLE("KATLA", 0xFF3FA7FF),
        SPLIT("BÖL", 0xFF46C27A);

        public final String label;
        public final int color;

        Act(String label, int color) {
            this.label = label;
            this.color = color;
        }
    }

    /** act null ise sadece bilgi mesajıdır (battın, blackjack). */
    /** chain: otomatik oyun için tercih sırası (ör. KATLA yoksa KART ÇEK). */
    public record Advice(Act act, String why, String note, List<Act> chain) {}

    private record Total(int t, boolean soft) {}

    private static Total total(List<Integer> hand) {
        int t = 0, aces = 0;
        for (int c : hand) {
            t += c;
            if (c == 11) aces++;
        }
        while (t > 21 && aces > 0) {
            t -= 10;
            aces--;
        }
        return new Total(t, aces > 0);
    }

    /** "A"->11, "J/Q/K"->10, "2".."10" -> sayı. */
    public static int value(String rank) {
        switch (rank.toUpperCase()) {
            case "A": return 11;
            case "J": case "Q": case "K": return 10;
            default: return Integer.parseInt(rank);
        }
    }

    private static String label(int v) {
        return v == 11 ? "A" : String.valueOf(v);
    }

    private static boolean pairSplit(int v, int d) {
        switch (v) {
            case 11: case 8: return true;
            case 9: return d <= 6 || d == 8 || d == 9;
            case 7: return d <= 7;
            case 6: return d <= 6;
            case 4: return d == 5 || d == 6;
            case 3: case 2: return d <= 7;
            default: return false; // 10'lar ve 5'ler toplam tablosuna düşer
        }
    }

    /** H, S, D (katla, olmazsa çek), Ds (katla, olmazsa dur) */
    private static String table(int t, boolean soft, int d) {
        if (!soft) {
            if (t <= 8) return "H";
            if (t == 9) return (d >= 3 && d <= 6) ? "D" : "H";
            if (t == 10) return d <= 9 ? "D" : "H";
            if (t == 11) return d <= 10 ? "D" : "H";
            if (t == 12) return (d >= 4 && d <= 6) ? "S" : "H";
            if (t <= 16) return d <= 6 ? "S" : "H";
            return "S";
        }
        if (t <= 14) return (d >= 5 && d <= 6) ? "D" : "H";
        if (t <= 16) return (d >= 4 && d <= 6) ? "D" : "H";
        if (t == 17) return (d >= 3 && d <= 6) ? "D" : "H";
        if (t == 18) {
            if (d >= 3 && d <= 6) return "Ds";
            if (d == 2) return "S";
            return d <= 8 ? "S" : "H";
        }
        return "S";
    }

    /** hand: kart değerleri (2-11, 10'lu kartlar 10, As 11). dealer: açık kart değeri. */
    public static Advice advise(List<Integer> hand, int dealer) {
        Total tt = total(hand);
        int t = tt.t();
        boolean soft = tt.soft();
        if (t > 21) return new Advice(null, "Battın (" + t + ")", "", List.of());
        if (t == 21 && hand.size() == 2) return new Advice(null, "Blackjack!", "", List.of());

        boolean first = hand.size() == 2;
        String insurance = dealer == 11 ? "Sigorta: ALMA" : "";

        String a = table(t, soft, dealer);
        String why = (soft ? "Yumuşak " : "Sert ") + t + " · Krupiye " + label(dealer);
        String note = "";
        List<Act> chain = new ArrayList<>();
        Act act;
        if (a.equals("D") || a.equals("Ds")) {
            Act fb = a.equals("Ds") ? Act.STAND : Act.HIT;
            if (!first) {
                act = fb;
            } else {
                act = Act.DOUBLE;
                note = a.equals("Ds") ? "Katlayamazsan DUR" : "Katlayamazsan KART ÇEK";
                chain.add(Act.DOUBLE);
                chain.add(fb);
            }
        } else {
            act = a.equals("H") ? Act.HIT : Act.STAND;
        }
        if (chain.isEmpty()) chain.add(act);

        if (first && hand.get(0).equals(hand.get(1)) && pairSplit(hand.get(0), dealer)) {
            List<Act> c2 = new ArrayList<>();
            c2.add(Act.SPLIT);
            c2.addAll(chain); // bölme butonu yoksa normal toplam stratejisi
            return new Advice(Act.SPLIT, "Çift " + label(hand.get(0)) + " · Krupiye " + label(dealer), insurance, c2);
        }
        if (!insurance.isEmpty()) note = note.isEmpty() ? insurance : note + " · " + insurance;
        return new Advice(act, why, note, chain);
    }
}
