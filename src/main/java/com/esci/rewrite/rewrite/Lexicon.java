package com.esci.rewrite.rewrite;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Tiny deterministic bilingual lexicon for the offline backend.
 *
 * <p>This is intentionally small and explicit. It is a fallback so the pipeline
 * can run without an API key, and it is reported as a limitation. A remote
 * model replaces it through {@link com.esci.rewrite.llm.LlmGateway}.
 */
public final class Lexicon {

    private static final Map<String, String> EN_ES = new LinkedHashMap<>();
    private static final Map<String, String> EN_JP = new LinkedHashMap<>();
    private static final Map<String, List<String>> EN_SYNONYMS = new LinkedHashMap<>();

    static {
        pairEs("jacket", "chaqueta");
        pairEs("coat", "abrigo");
        pairEs("shoes", "zapatos");
        pairEs("sneakers", "zapatillas");
        pairEs("dress", "vestido");
        pairEs("shirt", "camisa");
        pairEs("pants", "pantalones");
        pairEs("headphones", "auriculares");
        pairEs("earbuds", "audifonos");
        pairEs("phone", "telefono");
        pairEs("case", "funda");
        pairEs("watch", "reloj");
        pairEs("bag", "bolso");
        pairEs("bottle", "botella");
        pairEs("coffee", "cafe");
        pairEs("black", "negro");
        pairEs("blue", "azul");
        pairEs("red", "rojo");
        pairEs("white", "blanco");
        pairEs("women", "mujeres");
        pairEs("men", "hombres");
        pairEs("waterproof", "impermeable");
        pairEs("running", "correr");
        pairEs("chair", "silla");
        pairEs("desk", "escritorio");
        pairEs("lamp", "lampara");

        pairJp("jacket", "ジャケット");
        pairJp("coat", "コート");
        pairJp("shoes", "靴");
        pairJp("sneakers", "スニーカー");
        pairJp("dress", "ドレス");
        pairJp("shirt", "シャツ");
        pairJp("pants", "パンツ");
        pairJp("headphones", "ヘッドホン");
        pairJp("earbuds", "イヤホン");
        pairJp("phone", "電話");
        pairJp("case", "ケース");
        pairJp("watch", "時計");
        pairJp("bag", "バッグ");
        pairJp("bottle", "ボトル");
        pairJp("coffee", "コーヒー");
        pairJp("black", "黒");
        pairJp("blue", "青");
        pairJp("red", "赤");
        pairJp("white", "白");
        pairJp("women", "レディース");
        pairJp("men", "メンズ");
        pairJp("waterproof", "防水");
        pairJp("running", "ランニング");
        pairJp("chair", "椅子");
        pairJp("desk", "机");
        pairJp("lamp", "ランプ");

        synonyms("jacket", "coat", "outerwear", "windbreaker");
        synonyms("shoes", "sneakers", "footwear");
        synonyms("headphones", "earphones", "earbuds", "headset");
        synonyms("phone", "smartphone", "cellphone", "mobile");
        synonyms("case", "cover", "sleeve");
        synonyms("bag", "backpack", "tote", "purse");
        synonyms("bottle", "flask", "tumbler");
        synonyms("watch", "smartwatch", "wristwatch");
        synonyms("waterproof", "water-resistant", "rainproof");
        synonyms("running", "jogging", "training");
        synonyms("desk", "table", "workstation");
        synonyms("chair", "seat", "stool");
        synonyms("lamp", "light", "lighting");
        synonyms("women", "womens", "female", "ladies");
        synonyms("men", "mens", "male");
    }

    private Lexicon() {
    }

    private static void pairEs(String en, String es) {
        EN_ES.put(en, es);
        EN_SYNONYMS.computeIfAbsent(es, key -> new ArrayList<>()).add(en);
    }

    private static void pairJp(String en, String jp) {
        EN_JP.put(en, jp);
    }

    private static void synonyms(String key, String... values) {
        EN_SYNONYMS.computeIfAbsent(key, ignored -> new ArrayList<>()).addAll(List.of(values));
    }

    /** Translate a single token to English. Returns the input when unknown. */
    public static String toEnglish(String token, String sourceLocale) {
        String normalized = token == null ? "" : token.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return "";
        }
        if ("es".equalsIgnoreCase(sourceLocale)) {
            for (Map.Entry<String, String> entry : EN_ES.entrySet()) {
                if (entry.getValue().equals(normalized)) {
                    return entry.getKey();
                }
            }
        } else if ("jp".equalsIgnoreCase(sourceLocale) || "ja".equalsIgnoreCase(sourceLocale)) {
            for (Map.Entry<String, String> entry : EN_JP.entrySet()) {
                if (entry.getValue().equals(normalized)) {
                    return entry.getKey();
                }
            }
        }
        return normalized;
    }

    public static String fromEnglish(String token, String targetLocale) {
        String normalized = token == null ? "" : token.trim().toLowerCase(Locale.ROOT);
        if ("es".equalsIgnoreCase(targetLocale)) {
            return EN_ES.getOrDefault(normalized, "");
        }
        if ("jp".equalsIgnoreCase(targetLocale) || "ja".equalsIgnoreCase(targetLocale)) {
            return EN_JP.getOrDefault(normalized, "");
        }
        return "";
    }

    public static List<String> synonymsOf(String token) {
        return EN_SYNONYMS.getOrDefault(token == null ? "" : token.toLowerCase(Locale.ROOT), List.of());
    }

    /** Foreign commerce words used when constructing the code-switch group. */
    public static List<String> foreignTerms(String locale) {
        if ("es".equalsIgnoreCase(locale)) {
            return List.copyOf(EN_ES.values());
        }
        if ("jp".equalsIgnoreCase(locale) || "ja".equalsIgnoreCase(locale)) {
            return List.copyOf(EN_JP.values());
        }
        return List.of();
    }

    public static Map<String, String> englishToSpanish() {
        return Map.copyOf(EN_ES);
    }

    public static Map<String, String> englishToJapanese() {
        return Map.copyOf(EN_JP);
    }
}
