package ua.nika.holos;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    static final String PREFS = "holos";

    private SharedPreferences prefs;
    private TextView status;
    private Button modelButton, voiceButton, speedButton, variantButton, threadsButton, parallelButton, maxButton,
            watchButton, cacheButton, engineButton, piperThreadsButton, multiButton;
    private LinearLayout styleBox;
    private final Button[] piperVoiceButtons = new Button[3], piperSpeedButtons = new Button[3],
            piperToneButtons = new Button[3], piperVolumeButtons = new Button[3];
    private Button dictButton;
    // Ніка TTS 4 і 5: змішування голосів, паузи, профілі.
    private final Button[] srcButtons = new Button[3];
    private Button fallbackButton, numbersButton, pauseSentButton, pauseLangButton, profileButton;
    private CheckBox symbolsBox;
    private Button mainLangButton, scriptsButton;
    private static final int REQ_DICT_IMPORT = 51, REQ_BACKUP_SAVE = 52, REQ_BACKUP_LOAD = 53;

    private interface Picked {
        void got(String source);
    }
    private CheckBox abbrBox;
    private volatile boolean busy = false;
    private EditText testText;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile AudioTrack track;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 32, 32, 32);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextSize(20);
        root.addView(title);

        TextView info = new TextView(this);
        info.setText(R.string.main_info);
        info.setPadding(0, 16, 0, 16);
        root.addView(info);

        status = new TextView(this);
        status.setPadding(0, 8, 0, 16);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(status);

        // Версія 16: легкі голоси (Piper) — окремий голос для кожної мови.
        engineButton = new Button(this); // Ніка TTS: вибору рушія немає
        // Ніка TTS 5: пункти згруповані, групи згортаються й розгортаються.
        LinearLayout box = section(root, getString(R.string.sec_voices), "voices", true);
        for (int i = 0; i < PiperVoices.LANGS.length; i++) {
            final String lang = PiperVoices.LANGS[i];
            srcButtons[i] = button(box, "", v -> pickSource(lang));
            piperVoiceButtons[i] = button(box, "", v -> pickPiperVoice(lang));
            piperSpeedButtons[i] = button(box, "", v -> pickPiperSpeed(lang));
            piperToneButtons[i] = button(box, "", v -> pickPiperTone(lang));
            piperVolumeButtons[i] = button(box, "", v -> pickPiperVolume(lang));
        }
        // Ніка TTS 7: мультиголос — завантажити або видалити.
        multiButton = button(box, "", v -> {
            if (PiperVoices.have(this, PiperVoices.MULTI)) {
                new AlertDialog.Builder(this).setTitle(R.string.multi_delete_title)
                        .setMessage(R.string.multi_delete_msg)
                        .setPositiveButton(R.string.multi_delete_yes, (d, w) -> {
                            long freed = PiperVoices.deleteMulti(this);
                            refresh();
                            say(getString(R.string.multi_deleted, freed / 1048576));
                        })
                        .setNegativeButton(R.string.cancel, null).show();
            } else {
                downloadPiper(PiperVoices.MULTI);
            }
        });
        // Ніка TTS 5: визначення мови.
        box = section(root, getString(R.string.sec_lang), "lang", false);
        // Ніка TTS 6: які мови читати своїм голосом.
        TextView langsHint = new TextView(this);
        langsHint.setText(R.string.langs_on_hint);
        box.addView(langsHint);
        box.addView(langCheck(R.string.cb_lang_uk, PiperVoices.UK));
        box.addView(langCheck(R.string.cb_lang_ru, PiperVoices.RU));
        box.addView(langCheck(R.string.cb_lang_en, PiperVoices.EN));
        mainLangButton = button(box, "", v -> pickMainLang());
        box.addView(check(R.string.cb_keyboard, Lang.PREF_KEYBOARD, true));
        box.addView(check(R.string.cb_mlkit, Lang.PREF_MLKIT, true));
        box.addView(check(R.string.cb_ignore_digits, Lang.PREF_IGNORE_DIGITS, true));
        box.addView(check(R.string.cb_numbers_cyr, Lang.PREF_NUMBERS_CYR, false));
        scriptsButton = button(box, "", v -> pickScripts());
        box = section(root, getString(R.string.sec_dict), "dict", false);
        // Версія 17: Мій словник і скорочення по буквах.
        dictButton = button(box, "", v -> editDict());
        abbrBox = new CheckBox(this);
        abbrBox.setText(R.string.cb_abbr);
        abbrBox.setChecked(UserDict.abbr(this));
        abbrBox.setOnCheckedChangeListener((b, on) -> UserDict.setAbbr(this, on));
        box.addView(abbrBox);
        // Ніка TTS 4: словник з файла і поділитися словником; запасний голос, голос чисел, паузи.
        button(box, getString(R.string.btn_dict_import), v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/*");
            try {
                startActivityForResult(i, REQ_DICT_IMPORT);
            } catch (Exception e) {
                say(getString(R.string.err_file_open));
            }
        });
        button(box, getString(R.string.btn_dict_share), v -> {
            Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, UserDict.text(this))
                    .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.dict_title));
            startActivity(Intent.createChooser(i, getString(R.string.btn_dict_share)));
        });
        symbolsBox = new CheckBox(this);
        symbolsBox.setText(R.string.cb_symbols);
        symbolsBox.setChecked(Symbols.on(this));
        symbolsBox.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean(Symbols.PREF, on).apply());
        box.addView(symbolsBox);
        box = section(root, getString(R.string.sec_mix), "mix", false);
        fallbackButton = button(box, "", v -> pickFallback());
        numbersButton = button(box, "", v -> pickNumbers());
        pauseSentButton = button(box, "", v -> pickPause(true));
        pauseLangButton = button(box, "", v -> pickPause(false));
        box = section(root, getString(R.string.sec_profiles), "prof", false);
        // Ніка TTS 5: профілі і резервна копія.
        profileButton = button(box, "", v -> pickProfile());
        button(box, getString(R.string.btn_backup_save), v -> {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "nika-tts-settings.json");
            try {
                startActivityForResult(i, REQ_BACKUP_SAVE);
            } catch (Exception e) {
                say(getString(R.string.err_file_open));
            }
        });
        button(box, getString(R.string.btn_backup_load), v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            try {
                startActivityForResult(i, REQ_BACKUP_LOAD);
            } catch (Exception e) {
                say(getString(R.string.err_file_open));
            }
        });
        box = section(root, getString(R.string.sec_speed), "speed", false);
        piperThreadsButton = button(box, "", v -> pickPiperThreads());
        button(box, getString(R.string.btn_piper_delete), v -> {
            long freed = PiperVoices.deleteUnused(this);
            say(freed == 0 ? getString(R.string.delete_none) : getString(R.string.delete_done, freed / 1048576));
        });
        styleBox = new LinearLayout(this); // Ніка TTS: налаштування важкого голосу не показуються
        styleBox.setOrientation(LinearLayout.VERTICAL);

        // Версія 2: вибір моделі і прискорення.
        variantButton = button(styleBox, "", v -> pickVariant());
        modelButton = button(styleBox, "", v -> downloadModel());
        CheckBox xnn = new CheckBox(this);
        xnn.setText(R.string.cb_xnnpack);
        xnn.setChecked(Engine.xnnpack(this));
        xnn.setOnCheckedChangeListener((b, on) -> {
            prefs.edit().putBoolean("xnnpack", on).apply();
            Engine.reset();
        });
        styleBox.addView(xnn);
        threadsButton = button(styleBox, "", v -> pickThreads());
        parallelButton = button(styleBox, "", v -> pickParallel());
        maxButton = button(styleBox, "", v -> pickMax());
        CheckBox pauses = new CheckBox(this);
        pauses.setText(R.string.cb_pauses);
        pauses.setChecked(Engine.shortPauses(this));
        pauses.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean("short_pauses", on).apply());
        box.addView(pauses);
        button(styleBox, getString(R.string.btn_delete_other), v -> deleteOther());
        voiceButton = button(styleBox, "", v -> pickVoice());
        speedButton = button(styleBox, "", v -> pickSpeed());

        box = section(root, getString(R.string.sec_test), "test", false);
        testText = new EditText(this);
        testText.setHint(R.string.test_hint);
        testText.setContentDescription(getString(R.string.test_hint));
        box.addView(testText);
        button(box, getString(R.string.btn_listen), v -> listen());
        button(box, getString(R.string.btn_stop), v -> stopPlaying());
        button(box, getString(R.string.btn_tts), v -> {
            try {
                startActivity(new Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        });
        box = section(root, getString(R.string.sec_memory), "memory", false);
        // Ніка TTS 7: «Підготовка екрана» прибрана — голосам «Ніка» вона не потрібна.
        CheckBox mem = new CheckBox(this);
        mem.setText(R.string.cb_cache);
        mem.setChecked(PhraseCache.on(this));
        box.addView(mem);
        cacheButton = button(box, "", v -> pickCache());
        mem.setOnCheckedChangeListener((b, on) -> {
            prefs.edit().putBoolean("cache_on", on).apply();
            cacheButton.setVisibility(on ? View.VISIBLE : View.GONE);
            say(getString(on ? R.string.cache_on : R.string.cache_off));
        });
        cacheButton.setVisibility(PhraseCache.on(this) ? View.VISIBLE : View.GONE);
        button(box, getString(R.string.btn_cache_clear), v -> {
            PhraseCache.clear(this);
            say(getString(R.string.cache_cleared));
        });
        box = section(root, getString(R.string.sec_tools), "tools", false);
        button(box, getString(R.string.btn_diag_save), v -> say(getString(R.string.diag_saved, Diag.save(this))));
        button(box, getString(R.string.btn_diag_share), v -> Diag.share(this));
        // Ніка TTS 7: перевірка вимови і журнал — тут, у діагностиці.
        button(box, getString(R.string.btn_selftest), v -> selfTest());
        button(box, getString(R.string.btn_journal), v -> showJournal());

        CheckBox auto = new CheckBox(this);
        auto.setText(R.string.cb_auto_update);
        auto.setChecked(Updater.autoOn(this));
        auto.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean(Updater.PREF_AUTO, on).apply());
        box.addView(auto);
        button(box, getString(R.string.btn_update_now), v -> Updater.check(this, true, this::say));
        TextView ver = new TextView(this);
        ver.setText(getString(R.string.upd_version, Updater.current()));
        box.addView(ver);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
        // Версія 17: файли старих голосів більше не потрібні.
        long freedOld = PiperVoices.deleteOld(this);
        refresh();
        if (freedOld > 0) say(getString(R.string.old_deleted, freedOld / 1048576));
        Updater.autoCheck(this, this::say);
        PiperSynth.warm(this);
    }

    @Override
    protected void onDestroy() {
        stopPlaying();
        super.onDestroy();
    }

    /** Ніка TTS 5: група пунктів, що згортається; стан запам'ятовується. */
    private LinearLayout section(LinearLayout root, String title, String key, boolean openByDefault) {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 0, 0, 16);
        final Button head = new Button(this);
        head.setAllCaps(false);
        head.setTextSize(18);
        final boolean[] open = {prefs.getBoolean("sec_" + key, openByDefault)};
        Runnable show = () -> {
            String t = title + ", " + getString(open[0] ? R.string.sec_open : R.string.sec_closed);
            head.setText((open[0] ? "▼ " : "▶ ") + title);
            head.setContentDescription(t);
            box.setVisibility(open[0] ? View.VISIBLE : View.GONE);
        };
        show.run();
        head.setOnClickListener(v -> {
            open[0] = !open[0];
            prefs.edit().putBoolean("sec_" + key, open[0]).apply();
            show.run();
            head.announceForAccessibility(getString(open[0] ? R.string.sec_open : R.string.sec_closed));
        });
        root.addView(head);
        root.addView(box);
        return box;
    }

    /** Галочка, що зберігає себе в налаштуваннях. */
    /** Ніка TTS 6: вимикач мови; останню увімкнену вимкнути не можна. */
    private CheckBox langCheck(int text, String lang) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setChecked(prefs.getBoolean(Lang.PREF_ON + lang, true));
        cb.setOnCheckedChangeListener((b, on) -> {
            if (!on && Lang.enabledCount(this) <= 1) {
                b.setChecked(true);
                say(getString(R.string.langs_last));
                return;
            }
            prefs.edit().putBoolean(Lang.PREF_ON + lang, on).apply();
        });
        return cb;
    }

    private CheckBox check(int text, String key, boolean def) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setChecked(prefs.getBoolean(key, def));
        cb.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean(key, on).apply());
        return cb;
    }

    private Button button(LinearLayout root, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(l);
        root.addView(b);
        return b;
    }

    private void refresh() {
        boolean piper = PiperVoices.on(this);
        engineButton.setText(getString(piper ? R.string.btn_engine_piper : R.string.btn_engine_style));
        styleBox.setVisibility(piper ? View.GONE : View.VISIBLE);
        for (int i = 0; i < PiperVoices.LANGS.length; i++) {
            String lang = PiperVoices.LANGS[i];
            PiperVoices.PV nv = Mix.MULTI.equals(Mix.src(this, lang)) ? PiperVoices.MULTI : PiperVoices.chosen(this, lang);
            piperVoiceButtons[i].setText(getString(R.string.btn_piper_voice, PiperVoices.langLabel(this, lang), nv.name,
                    PiperVoices.have(this, nv) ? getString(R.string.piper_have) : getString(R.string.piper_not_have, nv.sizeMb)));
            // Ніка TTS 4: швидкість, тон і гучність — того голосу, яким зараз читається мова.
            String src = Mix.src(this, lang);
            PiperVoices.PV pv = Mix.settingsVoice(this, lang);
            srcButtons[i].setText(getString(R.string.btn_src, PiperVoices.langLabel(this, lang), Mix.srcLabel(this, src)));
            piperSpeedButtons[i].setText(getString(R.string.btn_speed, pv.name, Voices.speed(this, pv.id)));
            piperVoiceButtons[i].setVisibility(piper && !Mix.isSys(src) ? View.VISIBLE : View.GONE);
            piperSpeedButtons[i].setVisibility(piper ? View.VISIBLE : View.GONE);
            piperToneButtons[i].setText(getString(R.string.btn_tone, pv.name, Voices.tone(this, pv.id)));
            piperVolumeButtons[i].setText(getString(R.string.btn_volume, pv.name, Voices.volume(this, pv.id)));
            piperToneButtons[i].setVisibility(piper ? View.VISIBLE : View.GONE);
            piperVolumeButtons[i].setVisibility(piper ? View.VISIBLE : View.GONE);
        }
        boolean haveMulti = PiperVoices.have(this, PiperVoices.MULTI);
        multiButton.setText(haveMulti ? getString(R.string.btn_multi_have) : getString(R.string.btn_multi_get, PiperVoices.MULTI.sizeMb));
        dictButton.setText(getString(R.string.btn_dict, UserDict.count(this)));
        fallbackButton.setText(getString(R.string.btn_fallback, Mix.srcLabel(this, Mix.fallback(this))));
        String mp = Lang.mainPref(this);
        mainLangButton.setText(getString(R.string.btn_main_lang, Lang.AUTO.equals(mp)
                ? getString(R.string.main_lang_auto, PiperVoices.langLabel(this, Lang.main(this))) : PiperVoices.langLabel(this, mp)));
        int scriptsOn = 0;
        for (String[] sc : Mix.SCRIPTS) if (!Mix.script(this, sc[0]).isEmpty()) scriptsOn++;
        scriptsButton.setText(getString(R.string.btn_scripts, scriptsOn));
        numbersButton.setText(getString(R.string.btn_numbers, Mix.srcLabel(this, Mix.numbers(this))));
        pauseSentButton.setText(getString(R.string.btn_pause_sent, Mix.pauseSentence(this)));
        pauseLangButton.setText(getString(R.string.btn_pause_lang, Mix.pauseLang(this)));
        String ap = Profiles.active(this);
        profileButton.setText(ap.isEmpty() ? getString(R.string.btn_profiles_none) : getString(R.string.btn_profiles, ap));
        dictButton.setVisibility(piper ? View.VISIBLE : View.GONE);
        abbrBox.setVisibility(piper ? View.VISIBLE : View.GONE);
        piperThreadsButton.setText(getString(R.string.btn_piper_threads, PiperEngine.threads(this)));
        piperThreadsButton.setVisibility(piper ? View.VISIBLE : View.GONE);
        boolean have = Engine.haveModel(this);
        String var = Engine.variant(this);
        int vl = Engine.SPLIT.equals(var) ? R.string.variant_split : Engine.INT8.equals(var) ? R.string.variant_int8 : R.string.variant_full;
        variantButton.setText(getString(R.string.btn_variant, getString(vl)));
        modelButton.setText(have ? getString(R.string.btn_model_redo) : getString(R.string.btn_model_v, getString(vl)));
        threadsButton.setText(getString(R.string.btn_threads, Engine.threads(this)));
        parallelButton.setText(getString(R.string.btn_parallel, Engine.parallel(this)));
        maxButton.setText(getString(R.string.btn_max, Math.round(Engine.modelMax(this) * 100)));
        if (watchButton != null) watchButton.setText(getString(watchOn() ? R.string.btn_watch_on : R.string.btn_watch_off));
        if (cacheButton != null) cacheButton.setText(getString(R.string.btn_cache, sizeLabel(PhraseCache.limitMb(this)),
                PhraseCache.stats(this)));
        if (piper) {
            if (!PiperVoices.running()) {
                boolean any = false;
                for (String l : PiperVoices.LANGS) if (Mix.voiceFor(this, l) != null) any = true;
                status.setText(any ? getString(R.string.st_ready) : getString(R.string.st_piper_none));
            }
        } else if (!Store.running()) {
            status.setText(have ? (Engine.ready() ? getString(R.string.st_ready) : getString(R.string.st_have))
                    : getString(R.string.st_none));
        }
    }

    private void say(String text) {
        status.setText(text);
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------ легкі голоси (версія 16)

    private void pickEngine() {
        CharSequence[] items = {getString(R.string.engine_piper), getString(R.string.engine_style)};
        int checked = PiperVoices.on(this) ? 0 : 1;
        new AlertDialog.Builder(this).setTitle(R.string.engine_title)
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    PiperVoices.setOn(this, which == 0);
                    d.dismiss();
                    refresh();
                    say(items[which].toString());
                    if (which == 0) {
                        Engine.reset();
                        PiperSynth.warm(this);
                    } else {
                        PiperEngine.reset();
                        if (Engine.haveModel(this)) new Thread(() -> Engine.load(this)).start();
                    }
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void pickPiperVoice(String lang) {
        if (Mix.MULTI.equals(Mix.src(this, lang))) {
            // Ніка TTS 7: мова читається мультиголосом — кнопка завантажує його.
            if (PiperVoices.have(this, PiperVoices.MULTI)) say(getString(R.string.voice_have_already, PiperVoices.MULTI.name));
            else downloadPiper(PiperVoices.MULTI);
            return;
        }
        final List<PiperVoices.PV> list = PiperVoices.of(lang);
        PiperVoices.PV cur = PiperVoices.chosen(this, lang);
        // Версія 17: у мови один голос «Ніка» — кнопка одразу завантажує його.
        if (list.size() == 1) {
            PiperVoices.choose(this, cur);
            if (PiperVoices.have(this, cur)) say(getString(R.string.voice_have_already, cur.name));
            else downloadPiper(cur);
            return;
        }
        CharSequence[] items = new CharSequence[list.size()];
        int checked = -1;
        for (int i = 0; i < list.size(); i++) {
            PiperVoices.PV v = list.get(i);
            items[i] = v.name + ", " + PiperVoices.kindLabel(this, v) + ", "
                    + (PiperVoices.have(this, v) ? getString(R.string.piper_have) : getString(R.string.piper_not_have, v.sizeMb));
            if (cur.id.equals(v.id)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle(getString(R.string.piper_voice_title, PiperVoices.langLabel(this, lang)))
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    PiperVoices.PV v = list.get(which);
                    PiperVoices.choose(this, v);
                    d.dismiss();
                    refresh();
                    if (PiperVoices.have(this, v)) say(getString(R.string.voice_chosen, v.name));
                    else downloadPiper(v);
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void downloadPiper(PiperVoices.PV v) {
        if (PiperVoices.running()) {
            say(getString(R.string.busy));
            return;
        }
        say(getString(R.string.piper_dl_start, v.name, v.sizeMb));
        final int[] lastSaid = {-1};
        PiperVoices.download(this, v, new Store.Progress() {
            @Override
            public void onProgress(int percent, long done, long total) {
                String t = percent >= 0 ? getString(R.string.dl_pct, percent, done / 1048576, total / 1048576)
                        : getString(R.string.dl_mb, done / 1048576);
                status.setText(t);
                if (percent >= 0 && percent / 10 != lastSaid[0]) {
                    lastSaid[0] = percent / 10;
                    status.announceForAccessibility(getString(R.string.dl_pct_short, percent));
                }
            }

            @Override
            public void onDone(boolean ok, String error) {
                refresh();
                if (!ok) {
                    say(getString(R.string.dl_fail, error));
                    return;
                }
                say(getString(R.string.piper_dl_ok, v.name));
                PiperSynth.warm(MainActivity.this);
            }
        });
    }

    private void pickPiperSpeed(String lang) {
        final PiperVoices.PV v = Mix.settingsVoice(this, lang);
        CharSequence[] items = new CharSequence[Voices.SPEEDS.length];
        int checked = -1;
        for (int i = 0; i < items.length; i++) {
            items[i] = Voices.SPEEDS[i] + " %";
            if (Voices.SPEEDS[i] == Voices.speed(this, v.id)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle(getString(R.string.speed_title, v.name))
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    Voices.setSpeed(this, v.id, Voices.SPEEDS[which]);
                    refresh();
                    say(getString(R.string.btn_speed, v.name, Voices.SPEEDS[which]));
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** Версія 17: тон голосу мови. */
    private void pickPiperTone(String lang) {
        final PiperVoices.PV v = Mix.settingsVoice(this, lang);
        CharSequence[] items = new CharSequence[Voices.TONES.length];
        int checked = -1;
        for (int i = 0; i < items.length; i++) {
            items[i] = Voices.TONES[i] + " %";
            if (Voices.TONES[i] == Voices.tone(this, v.id)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle(getString(R.string.tone_title, v.name))
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    Voices.setTone(this, v.id, Voices.TONES[which]);
                    refresh();
                    say(getString(R.string.btn_tone, v.name, Voices.TONES[which]));
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** Версія 17: гучність голосу мови, до 300 %. */
    private void pickPiperVolume(String lang) {
        final PiperVoices.PV v = Mix.settingsVoice(this, lang);
        CharSequence[] items = new CharSequence[Voices.VOLUMES.length];
        int checked = -1;
        for (int i = 0; i < items.length; i++) {
            items[i] = Voices.VOLUMES[i] + " %";
            if (Voices.VOLUMES[i] == Voices.volume(this, v.id)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle(getString(R.string.volume_title, v.name))
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    Voices.setVolume(this, v.id, Voices.VOLUMES[which]);
                    refresh();
                    say(getString(R.string.btn_volume, v.name, Voices.VOLUMES[which]));
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** Версія 17: Мій словник — кожен рядок «слово = як читати». */
    private void editDict() {
        final EditText e = new EditText(this);
        e.setText(UserDict.text(this));
        e.setHint(R.string.dict_hint);
        e.setContentDescription(getString(R.string.dict_hint));
        e.setMinLines(6);
        e.setGravity(android.view.Gravity.TOP);
        new AlertDialog.Builder(this).setTitle(R.string.dict_title).setMessage(R.string.dict_msg).setView(e)
                .setPositiveButton(R.string.dict_save, (d, w) -> {
                    UserDict.setText(this, e.getText().toString());
                    refresh();
                    say(getString(R.string.btn_dict, UserDict.count(this)));
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    // ------------------------------------------------------------------ Ніка TTS 4: змішування голосів

    /** Звідки голос мови: «Ніка» або голос іншого синтезатора телефона. */
    private void pickSource(String lang) {
        CharSequence[] items = {getString(R.string.mix_nika), getString(R.string.mix_multi), getString(R.string.mix_other_engine)};
        String curSrc = Mix.src(this, lang);
        int checked = Mix.isSys(curSrc) ? 2 : Mix.MULTI.equals(curSrc) ? 1 : 0;
        new AlertDialog.Builder(this).setTitle(getString(R.string.mix_src_title, PiperVoices.langLabel(this, lang)))
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    d.dismiss();
                    if (which == 0) {
                        Mix.setSrc(this, lang, Mix.NIKA);
                        refresh();
                        say(getString(R.string.btn_src, PiperVoices.langLabel(this, lang), getString(R.string.mix_nika)));
                    } else if (which == 1) {
                        Mix.setSrc(this, lang, Mix.MULTI);
                        refresh();
                        say(getString(R.string.btn_src, PiperVoices.langLabel(this, lang), getString(R.string.mix_multi)));
                        if (!PiperVoices.have(this, PiperVoices.MULTI)) downloadPiper(PiperVoices.MULTI);
                    } else {
                        chooseSysVoice(lang, s -> {
                            Mix.setSrc(this, lang, s);
                            refresh();
                            say(getString(R.string.btn_src, PiperVoices.langLabel(this, lang), Mix.label(s)));
                        });
                    }
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** Вибір синтезатора телефона, потім його голосу (lang == null — будь-якої мови). */
    private void chooseSysVoice(String lang, Picked p) {
        List<android.speech.tts.TextToSpeech.EngineInfo> all;
        android.speech.tts.TextToSpeech probe = new android.speech.tts.TextToSpeech(this, st -> { });
        try {
            all = probe.getEngines();
        } finally {
            try {
                probe.shutdown();
            } catch (Exception ignored) { }
        }
        final List<android.speech.tts.TextToSpeech.EngineInfo> engines = new ArrayList<>();
        for (android.speech.tts.TextToSpeech.EngineInfo e : all) if (!getPackageName().equals(e.name)) engines.add(e);
        if (engines.isEmpty()) {
            say(getString(R.string.mix_no_engines));
            return;
        }
        CharSequence[] items = new CharSequence[engines.size()];
        for (int i = 0; i < items.length; i++) items[i] = engines.get(i).label;
        new AlertDialog.Builder(this).setTitle(R.string.mix_engine_title)
                .setItems(items, (d, which) -> loadSysVoices(engines.get(which), lang, p))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private static boolean sameLang(Locale loc, String lang) {
        if (lang == null) return true;
        if (loc == null) return false;
        if (lang.equalsIgnoreCase(loc.getLanguage())) return true;
        try {
            return new Locale(lang).getISO3Language().equalsIgnoreCase(loc.getISO3Language());
        } catch (Exception e) {
            return false;
        }
    }

    private void loadSysVoices(android.speech.tts.TextToSpeech.EngineInfo e, String lang, Picked p) {
        say(getString(R.string.mix_loading, e.label));
        final android.speech.tts.TextToSpeech[] h = new android.speech.tts.TextToSpeech[1];
        h[0] = new android.speech.tts.TextToSpeech(this, st -> runOnUiThread(() -> {
            final List<android.speech.tts.Voice> list = new ArrayList<>();
            if (st == android.speech.tts.TextToSpeech.SUCCESS && h[0] != null) {
                java.util.Set<android.speech.tts.Voice> vs = null;
                try {
                    vs = h[0].getVoices();
                } catch (Exception ignored) { }
                if (vs != null) for (android.speech.tts.Voice v : vs) if (sameLang(v.getLocale(), lang)) list.add(v);
            }
            try {
                h[0].shutdown();
            } catch (Exception ignored) { }
            java.util.Collections.sort(list, (a, b) -> {
                if (a.isNetworkConnectionRequired() != b.isNetworkConnectionRequired()) return a.isNetworkConnectionRequired() ? 1 : -1;
                return a.getName().compareTo(b.getName());
            });
            CharSequence[] items = new CharSequence[list.size() + 1];
            items[0] = getString(R.string.mix_engine_default);
            for (int i = 0; i < list.size(); i++) {
                android.speech.tts.Voice v = list.get(i);
                items[i + 1] = v.getName() + ", " + v.getLocale().getDisplayName()
                        + (v.isNetworkConnectionRequired() ? ", " + getString(R.string.mix_needs_net) : "");
            }
            if (st != android.speech.tts.TextToSpeech.SUCCESS) say(getString(R.string.mix_engine_fail, e.label));
            else if (list.isEmpty()) say(getString(R.string.mix_no_voices, e.label));
            new AlertDialog.Builder(this).setTitle(getString(R.string.mix_voice_title, e.label))
                    .setItems(items, (d, which) -> {
                        String name = which == 0 ? "" : list.get(which - 1).getName();
                        String label = which == 0 ? e.label : e.label + ": " + name;
                        p.got(Mix.sys(e.name, name, label));
                    })
                    .setNegativeButton(R.string.cancel, null).show();
        }), e.name);
    }

    /** Список для запасного голосу і голосу чисел. */
    private void pickMixSource(String title, String first, String firstValue, String cur, Picked p) {
        final List<String> vals = new ArrayList<>();
        List<CharSequence> names = new ArrayList<>();
        vals.add(firstValue);
        names.add(first);
        for (String l : PiperVoices.LANGS) {
            vals.add("nika|" + l);
            names.add(getString(R.string.mix_nika_lang, PiperVoices.langLabel(this, l)));
        }
        vals.add(Mix.MULTI);
        names.add(getString(R.string.mix_multi));
        vals.add("?");
        names.add(getString(R.string.mix_other_engine));
        int checked = Mix.isSys(cur) ? vals.size() - 1 : Math.max(0, vals.indexOf(cur));
        new AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(names.toArray(new CharSequence[0]), checked, (d, which) -> {
                    d.dismiss();
                    String v = vals.get(which);
                    if ("?".equals(v)) chooseSysVoice(null, p);
                    else p.got(v);
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    // ------------------------------------------------------------------ Ніка TTS 5: мова

    private void pickMainLang() {
        final String[] vals = {Lang.AUTO, PiperVoices.UK, PiperVoices.RU};
        CharSequence[] items = {getString(R.string.main_lang_auto, PiperVoices.langLabel(this, Lang.main(this))),
                PiperVoices.langLabel(this, PiperVoices.UK), PiperVoices.langLabel(this, PiperVoices.RU)};
        int checked = java.util.Arrays.asList(vals).indexOf(Lang.mainPref(this));
        new AlertDialog.Builder(this).setTitle(R.string.main_lang_title)
                .setSingleChoiceItems(items, Math.max(0, checked), (d, which) -> {
                    Lang.setMain(this, vals[which]);
                    d.dismiss();
                    refresh();
                    say(items[which].toString());
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** Писемності за Юнікодом: для кожної — свій голос. */
    private void pickScripts() {
        CharSequence[] items = new CharSequence[Mix.SCRIPTS.length];
        for (int i = 0; i < items.length; i++) {
            items[i] = Mix.SCRIPTS[i][1] + ": " + Mix.srcLabel(this, Mix.script(this, Mix.SCRIPTS[i][0]).isEmpty()
                    ? Mix.OFF : Mix.script(this, Mix.SCRIPTS[i][0]));
        }
        new AlertDialog.Builder(this).setTitle(R.string.scripts_title)
                .setItems(items, (d, which) -> {
                    final String key = Mix.SCRIPTS[which][0];
                    final String name = Mix.SCRIPTS[which][1];
                    pickMixSource(name, getString(R.string.script_off), Mix.OFF, Mix.script(this, key), s -> {
                        Mix.setScript(this, key, s);
                        refresh();
                        say(name + ": " + (s.isEmpty() ? getString(R.string.script_off) : Mix.srcLabel(this, s)));
                    });
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void pickFallback() {
        pickMixSource(getString(R.string.mix_fallback_title), getString(R.string.mix_auto), Mix.AUTO, Mix.fallback(this), s -> {
            Mix.setFallback(this, s);
            refresh();
            say(getString(R.string.btn_fallback, Mix.srcLabel(this, s)));
        });
    }

    private void pickNumbers() {
        pickMixSource(getString(R.string.mix_numbers_title), getString(R.string.mix_off), Mix.OFF, Mix.numbers(this), s -> {
            Mix.setNumbers(this, s);
            refresh();
            say(getString(R.string.btn_numbers, Mix.srcLabel(this, s)));
        });
    }

    private void pickPause(boolean sentence) {
        int cur = sentence ? Mix.pauseSentence(this) : Mix.pauseLang(this);
        CharSequence[] items = new CharSequence[Mix.PAUSES.length];
        int checked = -1;
        for (int i = 0; i < items.length; i++) {
            items[i] = getString(R.string.ms_value, Mix.PAUSES[i]);
            if (Mix.PAUSES[i] == cur) checked = i;
        }
        new AlertDialog.Builder(this).setTitle(sentence ? R.string.pause_sent_title : R.string.pause_lang_title)
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    if (sentence) Mix.setPauseSentence(this, Mix.PAUSES[which]);
                    else Mix.setPauseLang(this, Mix.PAUSES[which]);
                    d.dismiss();
                    refresh();
                    say(getString(sentence ? R.string.btn_pause_sent : R.string.btn_pause_lang, Mix.PAUSES[which]));
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    // ------------------------------------------------------------------ Ніка TTS 5: профілі

    private void pickProfile() {
        final List<String> names = Profiles.names(this);
        final String active = Profiles.active(this);
        List<CharSequence> items = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        items.add(getString(R.string.profile_new));
        acts.add(this::newProfile);
        if (!active.isEmpty()) {
            items.add(getString(R.string.profile_overwrite, active));
            acts.add(() -> {
                try {
                    Profiles.save(this, active);
                    say(getString(R.string.profile_saved, active));
                } catch (Exception e) {
                    say(String.valueOf(e.getMessage()));
                }
                refresh();
            });
        }
        for (String n : names) {
            items.add(getString(n.equals(active) ? R.string.profile_on_active : R.string.profile_on, n));
            acts.add(() -> {
                if (Profiles.load(this, n)) {
                    say(getString(R.string.profile_loaded, n));
                    recreate();
                }
            });
        }
        if (!names.isEmpty()) {
            items.add(getString(R.string.profile_delete));
            acts.add(() -> new AlertDialog.Builder(this).setTitle(R.string.profile_delete)
                    .setItems(names.toArray(new CharSequence[0]), (d, w) -> {
                        Profiles.delete(this, names.get(w));
                        refresh();
                        say(getString(R.string.profile_deleted, names.get(w)));
                    })
                    .setNegativeButton(R.string.cancel, null).show());
        }
        new AlertDialog.Builder(this).setTitle(R.string.profile_title)
                .setItems(items.toArray(new CharSequence[0]), (d, w) -> acts.get(w).run())
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void newProfile() {
        final EditText e = new EditText(this);
        e.setHint(R.string.profile_name);
        e.setContentDescription(getString(R.string.profile_name));
        e.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle(R.string.profile_new).setView(e)
                .setPositiveButton(R.string.dict_save, (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) {
                        say(getString(R.string.profile_name_empty));
                        return;
                    }
                    try {
                        Profiles.save(this, n);
                        say(getString(R.string.profile_saved, n));
                    } catch (Exception ex) {
                        say(String.valueOf(ex.getMessage()));
                    }
                    refresh();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        try {
            if (req == REQ_DICT_IMPORT) {
                int added = UserDict.merge(this, readText(uri));
                refresh();
                say(getString(R.string.dict_imported, added, UserDict.count(this)));
            } else if (req == REQ_BACKUP_SAVE) {
                try (java.io.OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new java.io.IOException("no file");
                    out.write(Profiles.backup(this).getBytes("UTF-8"));
                }
                say(getString(R.string.backup_saved));
            } else if (req == REQ_BACKUP_LOAD) {
                int n = Profiles.restoreBackup(this, readText(uri));
                say(getString(R.string.backup_loaded, n));
                recreate();
            }
        } catch (Exception e) {
            Journal.add(this, "файл: " + e);
            say(getString(R.string.err_file, String.valueOf(e.getMessage())));
        }
    }

    private String readText(android.net.Uri uri) throws Exception {
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new java.io.IOException("no file");
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                total += n;
                if (total > 5 * 1024 * 1024) throw new java.io.IOException("файл завеликий");
            }
            return bo.toString("UTF-8");
        }
    }

    private void pickPiperThreads() {
        final int[] opts = {1, 2, 3, 4};
        CharSequence[] items = new CharSequence[opts.length];
        int checked = -1;
        for (int i = 0; i < opts.length; i++) {
            items[i] = String.valueOf(opts[i]);
            if (opts[i] == PiperEngine.threads(this)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle(R.string.piper_threads_title)
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    prefs.edit().putInt("piper_threads", opts[which]).apply();
                    PiperEngine.reset();
                    refresh();
                    say(getString(R.string.btn_piper_threads, opts[which]));
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    // ------------------------------------------------------------------ модель

    private void downloadModel() {
        if (Store.running()) return;
        if (Engine.haveModel(this)) {
            new AlertDialog.Builder(this).setTitle(R.string.btn_model_redo).setMessage(R.string.model_redo_msg)
                    .setPositiveButton(R.string.yes, (d, w) -> startDownload())
                    .setNegativeButton(R.string.cancel, null).show();
            return;
        }
        startDownload();
    }

    private void startDownload() {
        say(getString(R.string.dl_start));
        final int[] lastSaid = {-1};
        Store.downloadModel(this, Engine.variant(this), new Store.Progress() {
            @Override
            public void onProgress(int percent, long done, long total) {
                String t = percent >= 0 ? getString(R.string.dl_pct, percent, done / 1048576, total / 1048576)
                        : getString(R.string.dl_mb, done / 1048576);
                status.setText(t);
                if (percent >= 0 && percent / 10 != lastSaid[0]) {
                    lastSaid[0] = percent / 10;
                    status.announceForAccessibility(getString(R.string.dl_pct_short, percent));
                }
            }

            @Override
            public void onDone(boolean ok, String error) {
                if (!ok) {
                    say(getString(R.string.dl_fail, error));
                    refresh();
                    return;
                }
                say(getString(R.string.dl_ok));
                new Thread(() -> {
                    boolean loaded = Engine.load(MainActivity.this);
                    main.post(() -> {
                        refresh();
                        say(loaded ? getString(R.string.st_ready) : getString(R.string.err_load, Engine.lastError));
                    });
                }).start();
            }
        });
    }

    // ------------------------------------------------------------------ голос і швидкість

    private void pickVoice() {
        final List<Voices.V> list = Voices.all(this);
        if (list.isEmpty()) return;
        Voices.V cur = Voices.chosen(this);
        CharSequence[] items = new CharSequence[list.size()];
        int checked = -1;
        for (int i = 0; i < list.size(); i++) {
            Voices.V v = list.get(i);
            String mark = v.main != 0 ? getString(R.string.voice_main) : "";
            items[i] = v.name + ", " + Voices.kindLabel(this, v) + mark;
            if (cur != null && cur.id.equals(v.id)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle(R.string.voice_title)
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    Voices.choose(this, list.get(which).id);
                    refresh();
                    say(getString(R.string.voice_chosen, list.get(which).name));
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void pickSpeed() {
        final Voices.V v = Voices.chosen(this);
        if (v == null) return;
        CharSequence[] items = new CharSequence[Voices.SPEEDS.length];
        int checked = -1;
        for (int i = 0; i < items.length; i++) {
            items[i] = Voices.SPEEDS[i] + " %";
            if (Voices.SPEEDS[i] == Voices.speed(this, v.id)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle(getString(R.string.speed_title, v.name))
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    Voices.setSpeed(this, v.id, Voices.SPEEDS[which]);
                    refresh();
                    say(getString(R.string.btn_speed, v.name, Voices.SPEEDS[which]));
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    // ------------------------------------------------------------------ прослухати

    private void pickVariant() {
        final java.util.List<String> keys = new java.util.ArrayList<>();
        final java.util.List<CharSequence> names = new java.util.ArrayList<>();
        if (SplitEngine.supported(this)) { keys.add(Engine.SPLIT); names.add(getString(R.string.variant_split)); }
        keys.add(Engine.FULL); names.add(getString(R.string.variant_full));
        keys.add(Engine.INT8); names.add(getString(R.string.variant_int8));
        int cur = Math.max(0, keys.indexOf(Engine.variant(this)));
        new AlertDialog.Builder(this).setTitle(R.string.variant_title)
                .setSingleChoiceItems(names.toArray(new CharSequence[0]), cur, (d, which) -> {
                    prefs.edit().putString("variant", keys.get(which)).apply();
                    Engine.reset();
                    refresh();
                    d.dismiss();
                    if (!Engine.haveModel(this)) say(getString(R.string.variant_need_download));
                    else say(names.get(which).toString());
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void pickThreads() {
        final int[] opts = {1, 2, 3, 4, 6, 8};
        CharSequence[] items = new CharSequence[opts.length];
        int checked = -1;
        for (int i = 0; i < opts.length; i++) {
            items[i] = String.valueOf(opts[i]);
            if (opts[i] == Engine.threads(this)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle(getString(R.string.threads_title, Runtime.getRuntime().availableProcessors()))
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    prefs.edit().putInt("threads", opts[which]).apply();
                    Engine.reset();
                    refresh();
                    say(getString(R.string.btn_threads, opts[which]));
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void pickParallel() {
        CharSequence[] items = {"1", "2", "3"};
        new AlertDialog.Builder(this).setTitle(R.string.parallel_title)
                .setSingleChoiceItems(items, Engine.parallel(this) - 1, (d, which) -> {
                    prefs.edit().putInt("parallel", which + 1).apply();
                    refresh();
                    say(getString(R.string.btn_parallel, which + 1));
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private boolean watchOn() {
        String en = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return en != null && en.contains(getPackageName() + "/");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (watchButton != null) refresh();
    }

    private String sizeLabel(int mb) {
        return mb >= 1024 ? (mb / 1024) + " ГБ" : mb + " МБ";
    }

    private void pickCache() {
        CharSequence[] items = new CharSequence[PhraseCache.SIZES_MB.length];
        int checked = -1;
        for (int i = 0; i < items.length; i++) {
            items[i] = sizeLabel(PhraseCache.SIZES_MB[i]);
            if (PhraseCache.SIZES_MB[i] == PhraseCache.limitMb(this)) checked = i;
        }
        new AlertDialog.Builder(this).setTitle(R.string.cache_title)
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    prefs.edit().putInt("cache_mb", PhraseCache.SIZES_MB[which]).apply();
                    new Thread(() -> PhraseCache.prune(this)).start();
                    refresh();
                    say(items[which].toString());
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void pickMax() {
        CharSequence[] items = new CharSequence[Engine.MAX_CHOICES.length];
        int checked = -1;
        for (int i = 0; i < items.length; i++) {
            items[i] = Math.round(Engine.MAX_CHOICES[i] * 100) + " %";
            if (Math.abs(Engine.MAX_CHOICES[i] - Engine.modelMax(this)) < 0.01f) checked = i;
        }
        new AlertDialog.Builder(this).setTitle(R.string.max_title)
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    Engine.setModelMax(this, Engine.MAX_CHOICES[which]);
                    refresh();
                    say(getString(R.string.btn_max, Math.round(Engine.MAX_CHOICES[which] * 100)));
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void deleteOther() {
        String cur = Engine.variant(this);
        long freed = 0;
        java.util.List<java.io.File> fs = new java.util.ArrayList<>();
        if (!Engine.SPLIT.equals(cur)) { fs.add(SplitEngine.frontFile(this)); fs.add(SplitEngine.decFile(this)); }
        if (!Engine.FULL.equals(cur)) fs.add(Engine.model(this, Engine.FULL));
        if (!Engine.INT8.equals(cur)) fs.add(Engine.model(this, Engine.INT8));
        for (java.io.File f : fs) if (f.exists()) { freed += f.length(); f.delete(); }
        if (freed == 0) say(getString(R.string.delete_none));
        else say(getString(R.string.delete_done, freed / 1048576));
    }

    private void listen() {
        if (busy) {
            say(getString(R.string.busy));
            return;
        }
        String text = testText.getText().toString().trim();
        if (text.isEmpty()) text = getString(R.string.sample_text);
        final String t = text;
        stopPlaying();
        busy = true;
        status.setText(R.string.synth_wait);
        new Thread(() -> {
            AudioTrack at = null;
            try {
                long t0 = System.currentTimeMillis();
                final boolean piper = PiperVoices.on(this);
                if (piper) {
                    if (!PiperSynth.ready(this)) throw new IllegalStateException(getString(R.string.err_no_piper_any));
                } else if (!Engine.load(this)) {
                    throw new IllegalStateException(Engine.lastError);
                }
                long loadMs = System.currentTimeMillis() - t0;
                Voices.V v = piper ? null : Voices.chosen(this);
                float[] style = piper ? null : Voices.style(this, v.id);
                float eff = piper ? 1f : Voices.speed(this, v.id) / 100f;
                at = newTrack();
                track = at;
                final AudioTrack player = at;
                final java.util.concurrent.LinkedBlockingQueue<byte[]> queue = new java.util.concurrent.LinkedBlockingQueue<>();
                Thread pt = new Thread(() -> {
                    try {
                        while (true) {
                            byte[] b = queue.take();
                            if (b.length == 0 || track != player) break;
                            player.write(b, 0, b.length);
                        }
                    } catch (Throwable ignored) { }
                });
                pt.start();
                final boolean[] started = {false};
                Synth.Sink sink = pcm -> {
                    if (track != player) return false;
                    if (!started[0]) {
                        started[0] = true;
                        player.play();
                    }
                    queue.add(pcm);
                    return true;
                };
                String stats = piper
                        ? PiperSynth.speak(this, t, eff, "прослухати, легкі голоси", sink, () -> track != player)
                        : Synth.speak(this, t, v.id, style, eff, "прослухати, голос " + v.name, sink, () -> track != player);
                queue.add(new byte[0]);
                final String msg = stats + (loadMs > 500 ? " " + getString(R.string.synth_load, loadMs) : "");
                main.post(() -> status.setText(msg));
                Diag.save(this);
            } catch (Throwable e) {
                Journal.add(this, "прослухати: помилка " + e);
                main.post(() -> say(getString(R.string.err_load, String.valueOf(e.getMessage()))));
            } finally {
                busy = false;
            }
        }).start();
    }

    private AudioTrack newTrack() {
        return new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(Engine.RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(Engine.RATE * 2 * 2)
                .build();
    }

    private void stopPlaying() {
        AudioTrack at = track;
        track = null;
        if (at != null) {
            try { at.stop(); } catch (Exception ignored) { }
            at.release();
        }
    }

    // ------------------------------------------------------------------ самоперевірка

    private void selfTest() {
        new Thread(() -> {
            String msg;
            try {
                if (!TextFront.load(this)) throw new IllegalStateException("meta.json");
                Lexicon.open(this);
                JSONArray a = new JSONArray(new String(Voices.read(this, "selftest.json"), "UTF-8"));
                int same = 0;
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    JSONArray want = o.getJSONArray("tokens");
                    long[] got = TextFront.tokens(o.getString("text"));
                    boolean ok = got.length == want.length();
                    for (int k = 0; ok && k < got.length; k++) ok = got[k] == want.getLong(k);
                    if (ok) same++;
                    else Journal.add(this, "самоперевірка НІ: " + o.getString("text") + " | " + o.optString("ipa")
                            + " | треба " + want + " | є " + java.util.Arrays.toString(got));
                }
                msg = getString(R.string.selftest_result, same, a.length(), Lexicon.size());
            } catch (Exception e) {
                msg = getString(R.string.err_load, String.valueOf(e));
            }
            Journal.add(this, msg);
            Diag.save(this);
            final String m = msg;
            main.post(() -> say(m));
        }).start();
    }

    // ------------------------------------------------------------------ журнал

    private void showJournal() {
        String text = Journal.read(this);
        if (text.isEmpty()) text = getString(R.string.journal_empty);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextIsSelectable(true);
        tv.setPadding(24, 24, 24, 24);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        final String all = text;
        new AlertDialog.Builder(this).setTitle(R.string.btn_journal).setView(sv)
                .setPositiveButton(R.string.copy, (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("journal", all));
                    say(getString(R.string.journal_copied));
                })
                .setNeutralButton(R.string.clear, (d, w) -> { Journal.clear(this); say(getString(R.string.journal_cleared)); })
                .setNegativeButton(R.string.cancel, null).show();
    }
}
