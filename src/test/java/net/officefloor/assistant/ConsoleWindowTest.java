package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link ConsoleWindow}.
 *
 * @author Daniel Sagenschneider
 */
public class ConsoleWindowTest {

	@TempDir
	Path folder;

	@Test
	public void headless() {
		List<String> command = new ConsoleWindow(this.folder.resolve("console")).command("https://example.test/");
		assertTrue(command.contains("--headless=new"), "Never shown: " + command);
		assertTrue(command.stream().noneMatch((option) -> option.startsWith("--class=")), "Not on the display");
		assertTrue(command.contains("--remote-debugging-address=127.0.0.1"), "Inside the container only");
		assertTrue(command.contains("--remote-debugging-port=" + ConsoleWindow.DEBUGGING_PORT));
	}

	@Test
	public void onlyWhileConnected() throws Exception {
		Path profile = this.folder.resolve("console");
		Files.createDirectories(profile.resolve("Default"));
		Files.writeString(profile.resolve("Default/Cookies"), "sign in");
		ConsoleWindow window = new ConsoleWindow(profile);
		assertFalse(window.isReady(), "Not readied");
		assertFalse(window.open(), "Not opened unless readied");
		window.ready(() -> false, (page) -> "https://signin.test/" + page);
		assertFalse(window.isReady(), "Not while disconnected");
		assertFalse(window.open(), "Not opened while disconnected");
		window.end();
		assertFalse(Files.exists(profile), "No sign in is kept");
	}

}
