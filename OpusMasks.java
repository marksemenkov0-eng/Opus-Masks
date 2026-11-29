package cat.boldha.opusmasks;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import cat.narezany.mods.api.MargyCPlugin;
import cat.narezany.mods.api.PluginContext;

/**
 * Opus Masks: фейковые модели в меню Claude, отвечает Opus 5.5.
 *
 * MargyC уже умеет «Мемные модели»: хранит их JSON-списком в SharedPreferences "claude_mods"
 * под ключом "fake_models" ({id, name, description, base, prompt}) и сам подменяет id на base
 * в запросах, а промпт кладёт в hidden_context. Мод просто синхронизирует туда свои модели
 * (id с префиксом margyc-meme-om-), не трогая модели, созданные вручную.
 */
public final class OpusMasks implements MargyCPlugin {
    private static final String STORE = "claude_mods";
    private static final String KEY = "fake_models";
    private static final String MY_PREFIX = "margyc-meme-om-";
    private static final String DEFAULT_BASE = "claude-opus-5-5";

    @Override
    public void onCreate(final PluginContext ctx) {
        final Application app = ctx.app();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final int n = sync(ctx, app);
                    if (n > 0 && ctx.getBoolean("toast")) {
                        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                Toast.makeText(app, "Opus Masks: " + n + " модел" + ending(n) + " на Opus 5.5",
                                        Toast.LENGTH_SHORT).show();
                            }
                        }, 2500);
                    }
                } catch (Throwable t) {
                    ctx.log("Opus Masks error: " + t);
                }
            }
        }, "opus-masks").start();
    }

    private static int sync(PluginContext ctx, Application app) throws Exception {
        SharedPreferences store = app.getSharedPreferences(STORE, Context.MODE_PRIVATE);
        JSONArray old = new JSONArray(store.getString(KEY, "[]"));
        JSONArray out = new JSONArray();

        // чужие (ручные) мемные модели оставляем как есть
        for (int i = 0; i < old.length(); i++) {
            JSONObject o = old.getJSONObject(i);
            if (!o.optString("id").startsWith(MY_PREFIX)) {
                out.put(o);
            }
        }

        int added = 0;
        if (ctx.getBoolean("enabled")) {
            String base = resolveBase(ctx, store);
            ctx.log("Opus Masks: base = " + base);
            String text = ctx.getString("models");
            if (text != null) {
                for (String raw : text.replace("\r", "").split("\n")) {
                    String line = raw.trim();
                    if (line.isEmpty() || line.startsWith("#")) {
                        continue;
                    }
                    String[] p = line.split("\\|", 3);
                    String name = p[0].trim();
                    if (name.isEmpty()) {
                        continue;
                    }
                    String desc = p.length > 1 ? p[1].trim() : "";
                    String prompt = p.length > 2 ? p[2].trim().replace("\\n", "\n") : "";
                    out.put(new JSONObject()
                            .put("id", MY_PREFIX + stableId(name))
                            .put("name", name)
                            .put("description", desc)
                            .put("base", base)
                            .put("prompt", prompt));
                    added++;
                }
            }
        }

        String json = out.toString();
        if (!json.equals(store.getString(KEY, "[]"))) {
            store.edit().putString(KEY, json).apply();
        }
        // если выбранная мемная модель была нашей и исчезла — сбросить выбор
        String sel = store.getString("fake_selected", "");
        if (sel.startsWith(MY_PREFIX) && !json.contains("\"" + sel + "\"")) {
            store.edit().putString("fake_selected", "").apply();
        }
        ctx.log("Opus Masks: " + added + " models synced");
        return added;
    }

    /** id настоящей модели: свой, иначе Opus 5.5 из запомненного меню, иначе claude-opus-5-5. */
    private static String resolveBase(PluginContext ctx, SharedPreferences store) {
        if ("Свой id".equals(ctx.getString("base"))) {
            String custom = ctx.getString("base_id");
            if (custom != null && !custom.trim().isEmpty()) {
                return custom.trim();
            }
        }
        try {
            JSONArray real = new JSONArray(store.getString("real_models", "[]"));
            for (int i = 0; i < real.length(); i++) {
                String id = real.getJSONObject(i).optString("id");
                String low = id.toLowerCase();
                if (low.contains("opus") && (low.contains("5-5") || low.contains("5.5")) && !id.startsWith("margyc-meme-")) {
                    return id;
                }
            }
        } catch (Exception ignored) {
        }
        return DEFAULT_BASE;
    }

    /** Один и тот же id для одного имени: выбор модели не слетает после перезапуска. */
    private static String stableId(String name) {
        return String.format("%08x", name.toLowerCase().hashCode());
    }

    private static String ending(int n) {
        int m10 = n % 10, m100 = n % 100;
        if (m10 == 1 && m100 != 11) return "ь";
        if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return "и";
        return "ей";
    }
}
