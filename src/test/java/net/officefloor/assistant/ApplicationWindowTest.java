package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link ApplicationWindow}.
 *
 * @author Daniel Sagenschneider
 */
public class ApplicationWindowTest {

	/**
	 * Certificate, with the hash of its public key as
	 * <code>openssl x509 -pubkey | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | base64</code>
	 * gives it.
	 */
	private static final String CERTIFICATE = """
			-----BEGIN CERTIFICATE-----
			MIIBPzCB56ADAgECAggFeD104OXeYDAKBggqhkjOPQQDAjAUMRIwEAYDVQQDEwls
			b2NhbGhvc3QwIBcNMjYxMjA1MTcyNDIwWhgPMjEyNjExMTExNzI0MjBaMBQxEjAQ
			BgNVBAMTCWxvY2FsaG9zdDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABAQm5yHr
			UZFo1Y0HMy8pDmqofM0JD+DbJXgHZAiFRJD2hE0fzRAbgvT8Y6sjiMg9CxzHVAaF
			oh6+OVdYBjrhklajITAfMB0GA1UdDgQWBBQizauCwGPCo3Wkwn6zOEQJrwjJbDAK
			BggqhkjOPQQDAgNHADBEAiAtEpePOc0JrbnU9qRhRCiq3HYFdNWvYbvpBueBVCdQ
			bQIgK4HQwLk2HQPJCw+ykQ4cF8yqN520qfMeUdXZJMSyV9A=
			-----END CERTIFICATE-----
			""";

	private static final String HASH = "Ff/kDd+UoOH6ARNv9JVBEn5wnSuKONdwJbXskgazt+o=";

	@TempDir
	Path folder;

	@Test
	public void trustsOnlyTheApplicationsCertificate() throws Exception {
		Path certificate = this.folder.resolve("certificate.pem");
		Files.writeString(certificate, CERTIFICATE);
		assertEquals(HASH, ApplicationWindow.publicKeyHash(certificate));
	}

	@Test
	public void findsTheLargestWindowOfItsClass() {
		String tree = """
				xwininfo: Window id: 0x3be (the root window) (has no name)

				  Root window id: 0x3be (the root window) (has no name)
				  Parent window id: 0x0 (none)
				     6 children:
				     0x400001 "Chromium clipboard": ("localhost" "OfficeAssistantApplication")  10x10+-100+-100  +-100+-100
				     0x400003 "Cake orders": ("localhost" "OfficeAssistantApplication")  614x259+0+0  +2704+100
				     0x200003 "OfficeAssistant": ("127.0.0.1" "Chromium")  1280x900+0+0  +0+0
				     0x500003 "Shifted": ("localhost" "Other")  800x600+0+0  +-26+40
				""";
		assertEquals(new ApplicationWindow.Geometry(2704, 100, 614, 259), ApplicationWindow.find(tree));
		assertNull(ApplicationWindow.find(tree.replace("OfficeAssistantApplication", "Chromium")), "Not shown");
		assertEquals(new ApplicationWindow.Geometry(-26, 40, 800, 600),
				ApplicationWindow.find(tree.replace("\"Other\"", "\"OfficeAssistantApplication\"")), "Partly off screen");
	}

	@Test
	public void opensWhereItWas() {
		ApplicationWindow window = new ApplicationWindow(this.folder.resolve("profile"));
		List<String> first = window.command("https://localhost:8443", HASH, null, null);
		assertTrue(first.contains("--window-size=1280,900"), "Its first size, the screen not known: " + first);
		assertTrue(first.stream().noneMatch((part) -> part.startsWith("--window-position")), "Not placed: " + first);
		assertTrue(first.stream().noneMatch((part) -> part.startsWith("--force-device-scale-factor")),
				"Not scaled: " + first);
		assertTrue(first.contains("--class=OfficeAssistantApplication"));
		assertTrue(first.contains("--ignore-certificate-errors-spki-list=" + HASH));
		assertTrue(first.contains("--user-data-dir=" + this.folder.resolve("profile")), "A profile of its own");
		assertTrue(first.contains("--remote-debugging-port=9222"), "The AI sees and works it");
		assertTrue(first.contains("--remote-debugging-address=127.0.0.1"), "Inside the container only");
		assertEquals("--app=https://localhost:8443", first.get(first.size() - 1));

		List<String> again = window.command("https://localhost:8443", HASH,
				new ApplicationWindow.Geometry(2704, 100, 614, 259), null);
		assertTrue(again.contains("--window-position=2704,100"), "Where it was: " + again);
		assertTrue(again.contains("--window-size=614,259"));
	}

	/**
	 * What <code>xpra info</code> lists, in part, for a laptop's screen of 3456 by
	 * 2160 at twice the size, with a second monitor to its left.
	 */
	private static final String INFO = """
			client.0.desktop_size=(5376, 2160)
			client.0.monitors.0.geometry=(0, 0, 1920, 1080)
			client.0.monitors.0.primary=False
			client.0.monitors.0.workarea=(0, 0, 1920, 1080)
			client.0.monitors.1.geometry=(1920, 0, 3456, 2160)
			client.0.monitors.1.primary=True
			client.0.monitors.1.workarea=(1920, 64, 3456, 2096)
			client.0.window.windows.4194307.scaling=(1, 1)
			display.dpi.default=0
			display.dpi.value=192
			display.dpi.x=192
			""";

	@Test
	public void findsThePersonsMainScreen() {
		assertEquals(new ApplicationWindow.Screen(new ApplicationWindow.Geometry(1920, 64, 3456, 2096), 2),
				ApplicationWindow.screen(INFO));
		assertEquals(new ApplicationWindow.Screen(new ApplicationWindow.Geometry(0, 0, 1920, 1080), 2),
				ApplicationWindow.screen(INFO.replace("primary=True", "primary=False")), "First when none primary");
		assertEquals(1.25, ApplicationWindow.screen(INFO.replace("=192", "=120")).scale(), "A quarter more");
		assertEquals(1, ApplicationWindow.screen(INFO.replace("=192", "=72")).scale(), "Never smaller");
		assertEquals(1, ApplicationWindow.screen(INFO.replace("display.dpi.value=192\n", "")).scale(), "Not given");
		assertNull(ApplicationWindow.screen("display.dpi.value=96\n"), "No client attached");
	}

	@Test
	public void opensFirstInTheMiddleOfTheScreenScaled() {
		ApplicationWindow window = new ApplicationWindow(this.folder.resolve("profile"));
		ApplicationWindow.Screen screen = ApplicationWindow.screen(INFO);
		assertEquals(new ApplicationWindow.Geometry(2438, 221, 2419, 1782), ApplicationWindow.first(screen),
				"Middle of the free area, large enough to use");

		List<String> first = window.command("https://localhost:8443", HASH, null, screen);
		assertTrue(first.contains("--force-device-scale-factor=2"), "Scaled as the desktop: " + first);
		assertTrue(first.contains("--window-position=1219,111"), "In scaled pixels: " + first);
		assertTrue(first.contains("--window-size=1210,891"));

		List<String> again = window.command("https://localhost:8443", HASH,
				new ApplicationWindow.Geometry(2704, 100, 614, 260), screen);
		assertTrue(again.contains("--window-position=1352,50"), "Where it was, in scaled pixels: " + again);
		assertTrue(again.contains("--window-size=307,130"));

		List<String> quarter = window.command("https://localhost:8443", HASH, null,
				new ApplicationWindow.Screen(new ApplicationWindow.Geometry(0, 0, 1920, 1080), 1.25));
		assertTrue(quarter.contains("--force-device-scale-factor=1.25"), "Part scaled: " + quarter);
	}

}
