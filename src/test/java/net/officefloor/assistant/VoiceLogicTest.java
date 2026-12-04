package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests turning what the person says into text.
 *
 * @author Daniel Sagenschneider
 */
public class VoiceLogicTest {

	/**
	 * Stands in for Whisper. Checks it is given a WAV file, then says the language
	 * it was asked for. Says nothing for a language it does not know, as Whisper
	 * does.
	 */
	private static final String WHISPER = String.join("\n", "#!/bin/sh", "while [ $# -gt 0 ]; do",
			"  case \"$1\" in", "    -f) sound=\"$2\" ;;", "    -l) language=\"$2\" ;;", "  esac", "  shift", "done",
			"[ \"$(head -c 4 \"$sound\")\" = \"RIFF\" ] || exit 9", "[ \"$language\" = \"zzz\" ] && exit 0",
			"[ \"$language\" = \"bad\" ] && exit 3", "echo \" [BLANK_AUDIO] Add a booking page.\"",
			"echo \" In $language.\"", "");

	@TempDir
	public Path folder;

	@Test
	public void turnsSoundIntoText() throws Exception {
		Path whisper = this.whisper();
		assertEquals("Add a booking page. In en.",
				VoiceLogic.transcribe(whisper, this.folder.resolve("model"), new byte[32000], "en"));
	}

	@Test
	public void asksForAnyLanguageWhenTheLanguageIsNotKnown() throws Exception {
		Path whisper = this.whisper();
		assertEquals("Add a booking page. In auto.",
				VoiceLogic.transcribe(whisper, this.folder.resolve("model"), new byte[32000], "zzz"));
	}

	@Test
	public void failsWhenWhisperFails() throws Exception {
		Path whisper = this.whisper();
		assertThrows(Exception.class,
				() -> VoiceLogic.transcribe(whisper, this.folder.resolve("model"), new byte[32000], "bad"));
	}

	@Test
	public void languageOfTheBrowser() {
		assertEquals("en", VoiceLogic.language("en-AU"));
		assertEquals("de", VoiceLogic.language("DE"));
		assertEquals("auto", VoiceLogic.language(null));
		assertEquals("auto", VoiceLogic.language(""));
		assertEquals("auto", VoiceLogic.language("-x ../../etc"));
	}

	@Test
	public void tidiesTheText() {
		assertEquals("", VoiceLogic.clean(" [BLANK_AUDIO]\n"));
		assertEquals("Add a page. Make it blue.", VoiceLogic.clean("\n Add a page.\n (music) Make it blue.\n"));
	}

	@Test
	public void readsEveryByteOfTheSound() throws Exception {
		byte[] sound = new byte[] { 1, -1, -128, 0, -1, 127 };
		// As OfficeFloor's request entity reads: each byte with its sign
		InputStream entity = new InputStream() {
			private int position = 0;

			@Override
			public int read() {
				return (this.position >= sound.length) ? -1 : sound[this.position++];
			}

			@Override
			public int available() {
				return sound.length - this.position;
			}
		};
		assertArrayEquals(sound, VoiceLogic.readSound(entity));
		assertArrayEquals(sound, VoiceLogic.readSound(new ByteArrayInputStream(sound)));
	}

	@Test
	public void knowsSilence() {
		assertTrue(VoiceLogic.isSilent(new byte[] { 0, 0, 20, 0, -20, -1 }));
		assertFalse(VoiceLogic.isSilent(new byte[] { 0, 0, 0, 16, 0, 0 }));
		assertFalse(VoiceLogic.isSilent(new byte[] { 0, 0, 0, -16, 0, 0 }));
	}

	@Test
	public void wrapsTheSamplesAsWav() {
		byte[] wav = VoiceLogic.wav(new byte[] { 1, 2, 3, 4 });
		ByteBuffer buffer = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
		assertEquals(48, wav.length);
		assertEquals("RIFF", new String(wav, 0, 4, StandardCharsets.US_ASCII));
		assertEquals(40, buffer.getInt(4), "Size after the first eight bytes");
		assertEquals(1, buffer.getShort(22), "One channel");
		assertEquals(16000, buffer.getInt(24), "Samples a second");
		assertEquals(16, buffer.getShort(34), "Bits in a sample");
		assertEquals(4, buffer.getInt(40), "Size of the samples");
		assertEquals(4, wav[47]);
	}

	private Path whisper() throws Exception {
		assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "Needs a shell to stand in for Whisper");
		Path whisper = this.folder.resolve("whisper");
		Files.writeString(whisper, WHISPER);
		assumeTrue(whisper.toFile().setExecutable(true), "Needs to make the stand in runnable");
		return whisper;
	}
}
