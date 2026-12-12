package ua.nika.holos;

import android.media.AudioFormat;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** Синтезатор мовлення «Голос Ніки» для Android: Ніка й інші програми вибирають його в «Синтезі мовлення». */
public class HolosTtsService extends TextToSpeechService {
    private volatile boolean stopped = false;

    @Override
    public void onCreate() {
        super.onCreate();
        // Версія 16: легкі голоси (Piper) — лише відкрити словники; живий важкий голос — завантажити модель.
        if (PiperVoices.on(this)) PiperSynth.warm(this);
        else new Thread(() -> Engine.load(this)).start();
    }

    @Override
    protected String[] onGetLanguage() {
        return new String[]{"ukr", "UKR", ""};
    }

    @Override
    protected int onIsLanguageAvailable(String lang, String country, String variant) {
        if ("ukr".equalsIgnoreCase(lang) || "uk".equalsIgnoreCase(lang)) {
            return country == null || country.isEmpty() ? TextToSpeech.LANG_AVAILABLE : TextToSpeech.LANG_COUNTRY_AVAILABLE;
        }
        return TextToSpeech.LANG_AVAILABLE;
    }

    @Override
    protected int onLoadLanguage(String lang, String country, String variant) {
        return onIsLanguageAvailable(lang, country, variant);
    }

    @Override
    public List<Voice> onGetVoices() {
        List<Voice> out = new ArrayList<>();
        if (PiperVoices.on(this)) {
            for (PiperVoices.PV v : PiperVoices.ALL) {
                Locale loc = PiperVoices.RU.equals(v.lang) ? new Locale("ru", "RU")
                        : PiperVoices.EN.equals(v.lang) ? new Locale("en", "US") : new Locale("uk", "UA");
                out.add(new Voice(Voices.PREFIX + v.id, loc, Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false,
                        new HashSet<String>()));
            }
            return out;
        }
        for (Voices.V v : Voices.all(this)) {
            out.add(new Voice(Voices.PREFIX + v.id, new Locale("uk", "UA"), Voice.QUALITY_VERY_HIGH,
                    Voice.LATENCY_HIGH, false, new HashSet<String>()));
        }
        return out;
    }

    @Override
    public String onGetDefaultVoiceNameFor(String lang, String country, String variant) {
        if (PiperVoices.on(this)) {
            String l = lang == null ? "" : lang.toLowerCase(Locale.US);
            String pl = l.startsWith("ru") ? PiperVoices.RU : l.startsWith("en") ? PiperVoices.EN : PiperVoices.UK;
            return Voices.PREFIX + PiperVoices.chosen(this, pl).id;
        }
        Voices.V v = Voices.chosen(this);
        return v == null ? null : Voices.PREFIX + v.id;
    }

    @Override
    public int onIsValidVoiceName(String voiceName) {
        return voiceName != null && voiceName.startsWith(Voices.PREFIX)
                && (Voices.byId(this, voiceName.substring(Voices.PREFIX.length())) != null
                    || PiperVoices.byId(voiceName.substring(Voices.PREFIX.length())) != null)
                ? TextToSpeech.SUCCESS : TextToSpeech.ERROR;
    }

    @Override
    public int onLoadVoice(String voiceName) {
        return onIsValidVoiceName(voiceName);
    }

    @Override
    protected void onStop() {
        stopped = true;
    }

    @Override
    protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
        stopped = false;
        CharSequence src = request.getCharSequenceText();
        String text = src != null ? src.toString() : "";
        if (text.trim().isEmpty()) {
            callback.start(Engine.RATE, AudioFormat.ENCODING_PCM_16BIT, 1);
            callback.done();
            return;
        }
        if (PiperVoices.on(this)) {
            synthPiper(request, callback, text);
            return;
        }
        if (!Engine.ready() && !Engine.load(this)) {
            callback.error(TextToSpeech.ERROR_NOT_INSTALLED_YET);
            return;
        }
        Voices.V v = Voices.forRequest(this, request.getVoiceName());
        float[] style = v == null ? null : Voices.style(this, v.id);
        if (style == null) {
            callback.error(TextToSpeech.ERROR_SYNTHESIS);
            return;
        }
        float eff = Math.max(0.3f, request.getSpeechRate() / 100f) * Voices.speed(this, v.id) / 100f;
        callback.start(Engine.RATE, AudioFormat.ENCODING_PCM_16BIT, 1);
        int mx = callback.getMaxBufferSize();
        final int max = mx <= 0 ? 4096 : mx;
        try {
            Prefetch.remember(this, v.id, eff);
            Synth.speak(this, text, v.id, style, eff, "Ніка", pcm -> {
                for (int off = 0; off < pcm.length && !stopped; off += max) {
                    callback.audioAvailable(pcm, off, Math.min(max, pcm.length - off));
                }
                return !stopped;
            }, () -> stopped);
            callback.done();
        } catch (Exception e) {
            Journal.add(this, "помилка синтезу: " + e + " текст=[" + (text.length() > 60 ? text.substring(0, 60) : text) + "]");
            callback.error(TextToSpeech.ERROR_SYNTHESIS);
        }
    }

    /** Версія 16: легкі голоси. Мову кожного шматка тексту голос визначає сам (українська, російська, англійська). */
    private void synthPiper(SynthesisRequest request, SynthesisCallback callback, String text) {
        if (!PiperSynth.ready(this)) {
            Journal.add(this, "немає жодного завантаженого легкого голосу");
            callback.error(TextToSpeech.ERROR_NOT_INSTALLED_YET);
            return;
        }
        float rate = Math.max(0.3f, request.getSpeechRate() / 100f);
        // Ніка TTS 5: мова, яку передала Ніка, — основна, якщо в налаштуваннях «як у телефоні».
        Lang.requestLang = request.getLanguage();
        callback.start(Engine.RATE, AudioFormat.ENCODING_PCM_16BIT, 1);
        int mx = callback.getMaxBufferSize();
        final int max = mx <= 0 ? 4096 : mx;
        try {
            Prefetch.rememberRate(this, rate);
            PiperSynth.speak(this, text, rate, "Ніка", pcm -> {
                for (int off = 0; off < pcm.length && !stopped; off += max) {
                    callback.audioAvailable(pcm, off, Math.min(max, pcm.length - off));
                }
                return !stopped;
            }, () -> stopped);
            callback.done();
        } catch (Exception e) {
            Journal.add(this, "помилка синтезу (легкі голоси): " + e + " текст=[" + (text.length() > 60 ? text.substring(0, 60) : text) + "]");
            callback.error(TextToSpeech.ERROR_SYNTHESIS);
        }
    }
}
