package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link AwsWindow}.
 *
 * @author Daniel Sagenschneider
 */
public class AwsWindowTest {

	@TempDir
	Path folder;

	@Test
	public void apartAndDrivenByNothing() {
		AwsWindow window = new AwsWindow(this.folder.resolve("aws"));
		List<String> command = window.command(List.of(), "https://signin.test/v1/authorize?a=1&b=2", null, null,
				null);
		assertTrue(command.contains("--class=OfficeAssistantAws"), "Apart from the web window");
		assertTrue(command.contains("--user-data-dir=" + this.folder.resolve("aws")), "Its own profile");
		assertFalse(command.stream().anyMatch((option) -> option.startsWith("--remote-debugging")),
				"Nothing drives it, not the AI: " + command);
		assertFalse(command.stream().anyMatch((option) -> option.startsWith("--app")), "Its address bar shows");
		assertEquals("https://signin.test/v1/authorize?a=1&b=2", command.get(command.size() - 1),
				"Its whole address, as an argument");
	}

	@Test
	public void anotherPageGoesToTheWindowOpen() {
		AwsWindow window = new AwsWindow(this.folder.resolve("aws"));
		List<String> command = window.another("https://signin.test/v1/authorize?a=1");
		assertTrue(command.contains("--user-data-dir=" + this.folder.resolve("aws")), "Same profile, so same window");
		assertFalse(command.stream().anyMatch((option) -> option.startsWith("--remote-debugging")));
		assertEquals("https://signin.test/v1/authorize?a=1", command.get(command.size() - 1));
	}

}
