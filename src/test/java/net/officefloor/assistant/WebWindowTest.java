package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link WebWindow}.
 *
 * @author Daniel Sagenschneider
 */
public class WebWindowTest {

	@TempDir
	Path folder;

	@Test
	public void isABrowserBesideTheApplications() {
		WebWindow window = new WebWindow(this.folder.resolve("web"));
		List<String> command = window.command("file:///start.html");
		assertTrue(command.contains("--class=OfficeAssistantWeb"), "Found apart from the application's window");
		assertTrue(command.contains("--remote-debugging-port=9223"), "Not the application's 9222");
		assertTrue(command.contains("--remote-debugging-address=127.0.0.1"), "Inside the container only");
		assertTrue(command.contains("--user-data-dir=" + this.folder.resolve("web")), "Its own profile");
		assertEquals("file:///start.html", command.get(command.size() - 1),
				"A browser with its address bar and tabs, as the person uses it too");
		assertFalse(command.stream().anyMatch((option) -> option.startsWith("--app")));
		assertFalse(command.stream().anyMatch((option) -> option.contains("extension")), "No seed users");
		assertEquals("http://127.0.0.1:9223", window.getDebuggingAddress());
	}

	@Test
	public void saysWhatItIsFor() {
		String page = WebWindow.startPage();
		assertTrue(page.contains("Office Assistant looks at websites here"), page);
		assertTrue(page.contains("You can use it too"), page);
	}

	@Test
	public void foundOnTheDisplayByItsClass() {
		String tree = """
				     0x600003 "Acme Bakery - Chromium": ("chromium (/home/assistant/.config/officeassistant/web)" "OfficeAssistantWeb")  1100x800+0+0  +100+50
				     0x400003 "Application": ("127.0.0.1" "OfficeAssistantApplication")  800x600+0+0  +900+60
				""";
		assertEquals(new DisplayWindow.Geometry(100, 50, 1100, 800), DisplayWindow.find(tree, WebWindow.WINDOW_CLASS));
		assertEquals(new DisplayWindow.Geometry(900, 60, 800, 600), ApplicationWindow.find(tree));
	}

}
