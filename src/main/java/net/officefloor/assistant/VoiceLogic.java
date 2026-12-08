package net.officefloor.assistant;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import net.officefloor.server.http.ServerHttpConnection;

/**
 * Turns what the person says into text, for the prompt.
 * <p>
 * The browser records the person, and sends the sound as plain samples: 16 bit,
 * one channel, 16000 a second, lowest byte first. It sends them in parts, as the
 * web server accepts only small requests. Whisper then turns them into text
 * inside this container, so the person's voice never leaves their computer.
 * <p>
 * Whisper takes seconds, so the browser asks for the text until it is ready.
 * Nothing the person says is written to a log.
 *
 * @author Daniel Sagenschneider
 */
public class VoiceLogic {

	/**
	 * Environment variable naming the Whisper program.
	 */
	public static final String WHISPER_ENVIRONMENT_VARIABLE = "OFFICEASSISTANT_WHISPER";

	/**
	 * Whisper program when not named, as in the image.
	 */
	public static final String DEFAULT_WHISPER = "/usr/local/bin/whisper-cli";

	/**
	 * Environment variable naming the Whisper model.
	 */
	public static final String MODEL_ENVIRONMENT_VARIABLE = "OFFICEASSISTANT_WHISPER_MODEL";

	/**
	 * Whisper model when not named, as in the image.
	 */
	public static final String DEFAULT_MODEL = "/usr/local/share/officeassistant/whisper/ggml-base.bin";

	/**
	 * Language asking Whisper to work out the language itself.
	 */
	static final String ANY_LANGUAGE = "auto";

	/**
	 * Samples in a second of sound.
	 */
	static final int SAMPLE_RATE = 16000;

	/**
	 * Bytes in a second of sound.
	 */
	private static final int SECOND = SAMPLE_RATE * 2;

	/**
	 * Most sound accepted in one recording: two minutes.
	 */
	private static final int MAX_AUDIO = 2 * 60 * SECOND;

	/**
	 * Loudest a sample can be, of 32767, for the sound to still count as silence.
	 */
	private static final int QUIET = 300;

	/**
	 * Most recordings kept at once.
	 */
	private static final int MAX_RECORDINGS = 8;

	/**
	 * How long a recording is kept.
	 */
	private static final long KEPT = Duration.ofMinutes(10).toNanos();

	/**
	 * Longest to wait for Whisper.
	 */
	private static final Duration TIMEOUT = Duration.ofMinutes(5);

	/**
	 * State while the browser is still sending the sound.
	 */
	private static final String RECEIVING = "receiving";

	/**
	 * State while Whisper is working.
	 */
	private static final String WORKING = "working";

	/**
	 * State once the text is ready.
	 */
	private static final String DONE = "done";

	/**
	 * State when there is no text.
	 */
	private static final String FAILED = "failed";

	/**
	 * Recordings by identifier.
	 */
	private static final Map<String, Recording> recordings = new ConcurrentHashMap<>();

	/**
	 * Runs Whisper one recording at a time, so it does not slow the computer.
	 */
	private static final ExecutorService whisper = Executors.newSingleThreadExecutor((runnable) -> {
		Thread thread = new Thread(runnable, "voice");
		thread.setDaemon(true);
		return thread;
	});

	/**
	 * Obtains the Whisper program.
	 *
	 * @return Whisper program.
	 */
	public static Path getWhisper() {
		return path(WHISPER_ENVIRONMENT_VARIABLE, DEFAULT_WHISPER);
	}

	/**
	 * Obtains the Whisper model.
	 *
	 * @return Whisper model.
	 */
	public static Path getModel() {
		return path(MODEL_ENVIRONMENT_VARIABLE, DEFAULT_MODEL);
	}

	/**
	 * Answers <code>POST /api/voice</code>: takes the next part of a recording, and
	 * starts turning it into text once it has the last part.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to read or write.
	 */
	public void addAudio(ServerHttpConnection connection) throws IOException {
		Path program = getWhisper();
		Path model = getModel();
		if (!Files.isExecutable(program) || !Files.isReadable(model)) {
			AiSessionLogic.error(connection, 503, "Voice is not ready here. Type what you need instead.");
			return;
		}
		byte[] part = readSound(connection.getRequest().getEntity());
		String id = AiSessionLogic.query(connection, "recording");
		Recording recording;
		if (id == null) {
			id = startRecording();
			if (id == null) {
				AiSessionLogic.error(connection, 503, "Voice is busy. Wait a moment, then try again.");
				return;
			}
			recording = recordings.get(id);
		} else {
			recording = recordings.get(id);
			if (recording == null) {
				AiSessionLogic.error(connection, 404, "There is no such recording.");
				return;
			}
		}
		boolean last = "true".equals(AiSessionLogic.query(connection, "last"));
		String language = language(AiSessionLogic.query(connection, "language"));
		synchronized (recording) {
			if (!RECEIVING.equals(recording.state)) {
				AiSessionLogic.error(connection, 409, "That recording has already been sent.");
				return;
			}
			if ((recording.audio.size() + part.length) > MAX_AUDIO) {
				recordings.remove(id);
				AiSessionLogic.error(connection, 413, "That was too long. Keep it under two minutes.");
				return;
			}
			recording.audio.write(part, 0, part.length);
			if (last) {
				byte[] audio = recording.audio.toByteArray();
				recording.audio = null;
				if ((audio.length < (SECOND / 2)) || ((audio.length % 2) != 0) || isSilent(audio)) {
					recordings.remove(id);
					AiSessionLogic.error(connection, 400, "Nothing was heard. Press Speak and try again.");
					return;
				}
				recording.state = WORKING;
				whisper.execute(() -> finish(recording, program, model, audio, language));
			}
		}
		AiSessionLogic.writeJson(connection, 200, Map.of("id", id));
	}

	/**
	 * Answers <code>GET /api/voice</code>: the text of a recording, once ready.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getText(ServerHttpConnection connection) throws IOException {
		Map<String, Object> answer = text(AiSessionLogic.query(connection, "recording"));
		if (answer == null) {
			AiSessionLogic.error(connection, 404, "There is no such recording.");
			return;
		}
		AiSessionLogic.writeJson(connection, 200, answer);
	}

	/**
	 * Starts a recording, unless too many are still being sent or turned into
	 * text. Those done are not counted, so a person answering question after
	 * question by voice is never told voice is busy.
	 *
	 * @return Identifier of the recording, or <code>null</code> when busy.
	 */
	static String startRecording() {
		synchronized (recordings) {
			long now = System.nanoTime();
			recordings.values().removeIf((old) -> (now - old.created) > KEPT);
			if (recordings.values().stream().filter(VoiceLogic::isBusy).count() >= MAX_RECORDINGS) {
				return null;
			}
			String id = UUID.randomUUID().toString().replace("-", "");
			recordings.put(id, new Recording());
			return id;
		}
	}

	/**
	 * Obtains the state of a recording, with its text once ready. Once done,
	 * it is given only this once, so is no longer kept.
	 *
	 * @param id Identifier of the recording.
	 * @return State, text and message, or <code>null</code> when there is no
	 *         such recording.
	 */
	static Map<String, Object> text(String id) {
		Recording recording = (id != null) ? recordings.get(id) : null;
		if (recording == null) {
			return null;
		}
		Map<String, Object> answer = new LinkedHashMap<>();
		synchronized (recording) {
			answer.put("state", recording.state);
			answer.put("text", recording.text);
			answer.put("message", recording.message);
			if (!isBusy(recording)) {
				recordings.remove(id);
			}
		}
		return answer;
	}

	/**
	 * Turns a recording into text, as once its last part is sent.
	 *
	 * @param id       Identifier of the recording.
	 * @param program  Whisper program.
	 * @param model    Whisper model.
	 * @param audio    Sound of the recording.
	 * @param language Language the person likely speaks.
	 */
	static void transcribe(String id, Path program, Path model, byte[] audio, String language) {
		Recording recording = recordings.get(id);
		synchronized (recording) {
			recording.audio = null;
			recording.state = WORKING;
		}
		finish(recording, program, model, audio, language);
	}

	/**
	 * Most recordings still being sent or turned into text at once.
	 */
	static int maxRecordings() {
		return MAX_RECORDINGS;
	}

	/**
	 * Indicates whether a recording is still being sent or turned into text.
	 */
	private static boolean isBusy(Recording recording) {
		synchronized (recording) {
			return RECEIVING.equals(recording.state) || WORKING.equals(recording.state);
		}
	}

	/**
	 * Turns the recording into text, and keeps it for the browser.
	 *
	 * @param recording Recording.
	 * @param program   Whisper program.
	 * @param model     Whisper model.
	 * @param audio     Sound of the recording.
	 * @param language  Language the person likely speaks.
	 */
	private static void finish(Recording recording, Path program, Path model, byte[] audio, String language) {
		String text = null;
		String message = null;
		try {
			text = transcribe(program, model, audio, language);
			if (text.isEmpty()) {
				message = "No words were heard. Check your microphone, then press Speak and try again.";
			}
		} catch (Exception ex) {
			message = "Your words could not be turned into text. Try again, or type what you need.";
		}
		synchronized (recording) {
			recording.state = (message == null) ? DONE : FAILED;
			recording.text = (message == null) ? text : null;
			recording.message = message;
		}
	}

	/**
	 * Turns sound into text with Whisper.
	 *
	 * @param program  Whisper program.
	 * @param model    Whisper model.
	 * @param audio    Sound, as 16 bit samples of one channel, 16000 a second.
	 * @param language Language the person likely speaks, or {@link #ANY_LANGUAGE}.
	 * @return Text. Empty when no words were heard.
	 * @throws Exception If Whisper fails.
	 */
	static String transcribe(Path program, Path model, byte[] audio, String language) throws Exception {
		Path folder = Files.createTempDirectory("officeassistant-voice");
		Path sound = folder.resolve("voice.wav");
		Path words = folder.resolve("voice.txt");
		try {
			Files.write(sound, wav(audio));
			String text = run(program, model, sound, words, language);
			if (text.isEmpty() && !ANY_LANGUAGE.equals(language)) {
				// Whisper says nothing for a language it does not know
				text = run(program, model, sound, words, ANY_LANGUAGE);
			}
			return text;
		} finally {
			Files.deleteIfExists(sound);
			Files.deleteIfExists(words);
			Files.deleteIfExists(folder);
		}
	}

	/**
	 * Runs Whisper.
	 *
	 * @param program  Whisper program.
	 * @param model    Whisper model.
	 * @param sound    File of the sound.
	 * @param words    File Whisper's text is written to.
	 * @param language Language.
	 * @return Text.
	 * @throws Exception If Whisper fails.
	 */
	private static String run(Path program, Path model, Path sound, Path words, String language) throws Exception {
		int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
		Process process = new ProcessBuilder(List.of(program.toString(), "-m", model.toString(), "-f",
				sound.toString(), "-l", language, "-t", String.valueOf(threads), "-nt", "-np"))
				.redirectOutput(words.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
		try {
			process.getOutputStream().close();
			if (!process.waitFor(TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
				throw new IOException("Whisper took too long");
			}
			if (process.exitValue() != 0) {
				throw new IOException("Whisper failed with " + process.exitValue());
			}
		} finally {
			process.destroyForcibly();
		}
		return clean(Files.readString(words, StandardCharsets.UTF_8));
	}

	/**
	 * Reads the sound of a request.
	 * <p>
	 * OfficeFloor 4.0.2 gives each byte with its sign, so a byte of 255 reads as the
	 * end of the request, and sound has many of those. So this reads by how much
	 * is left, which is right with or without that.
	 *
	 * @param entity Entity of the request.
	 * @return Sound.
	 * @throws IOException If fails to read.
	 */
	static byte[] readSound(InputStream entity) throws IOException {
		ByteArrayOutputStream sound = new ByteArrayOutputStream(Math.max(32, entity.available()));
		while (entity.available() > 0) {
			sound.write(entity.read());
		}
		return sound.toByteArray();
	}

	/**
	 * Works out whether the sound is too quiet to hold words, as from a microphone
	 * that is muted. Whisper makes up a word or two for silence.
	 *
	 * @param audio Sound, as 16 bit samples, lowest byte first.
	 * @return Whether it is silent.
	 */
	static boolean isSilent(byte[] audio) {
		for (int index = 0; (index + 1) < audio.length; index += 2) {
			int sample = (audio[index] & 0xff) | (audio[index + 1] << 8);
			if (Math.abs(sample) >= QUIET) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Tidies Whisper's text into one line, without its notes on sounds that are not
	 * words, such as <code>[BLANK_AUDIO]</code>.
	 *
	 * @param text Whisper's text.
	 * @return Tidied text.
	 */
	static String clean(String text) {
		return text.replaceAll("\\[[^\\]]*\\]|\\([^)]*\\)", " ").replaceAll("\\s+", " ").trim();
	}

	/**
	 * Works out the language to tell Whisper, from the language of the browser.
	 *
	 * @param browser Language of the browser, such as <code>en-AU</code>. May be
	 *                <code>null</code>.
	 * @return Language, such as <code>en</code>, or {@link #ANY_LANGUAGE}.
	 */
	static String language(String browser) {
		if (browser == null) {
			return ANY_LANGUAGE;
		}
		String language = browser.split("[-_]", 2)[0].toLowerCase(Locale.ROOT);
		return language.matches("[a-z]{2,3}") ? language : ANY_LANGUAGE;
	}

	/**
	 * Wraps the samples as a WAV file, which Whisper reads.
	 *
	 * @param audio Sound, as 16 bit samples of one channel, 16000 a second.
	 * @return WAV file.
	 */
	static byte[] wav(byte[] audio) {
		ByteBuffer wav = ByteBuffer.allocate(44 + audio.length).order(ByteOrder.LITTLE_ENDIAN);
		wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + audio.length);
		wav.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
		wav.putShort((short) 1).putShort((short) 1).putInt(SAMPLE_RATE).putInt(SECOND);
		wav.putShort((short) 2).putShort((short) 16);
		wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(audio.length);
		wav.put(audio);
		return wav.array();
	}

	private static Path path(String environmentVariable, String defaultPath) {
		String path = System.getenv(environmentVariable);
		return Path.of(((path == null) || path.isBlank()) ? defaultPath : path);
	}

	/**
	 * What the person said, while it is received and turned into text.
	 */
	private static class Recording {

		/**
		 * When the recording started.
		 */
		private final long created = System.nanoTime();

		/**
		 * Sound received so far. Let go once Whisper has it.
		 */
		private ByteArrayOutputStream audio = new ByteArrayOutputStream();

		/**
		 * State of the recording.
		 */
		private String state = RECEIVING;

		/**
		 * Text of the recording, once ready.
		 */
		private String text = null;

		/**
		 * What to tell the person when there is no text.
		 */
		private String message = null;
	}
}
