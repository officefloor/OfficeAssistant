package net.officefloor.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <p>
 * The application's window: Chromium with a profile of its own, on the xpra
 * display the person sees, trusting only the application's own certificate.
 * <p>
 * Its place and size are read from the display before it closes, and given
 * when it opens again. The difference between where it was asked to open and
 * where it opened, such as its frame, is taken off the next time, so it does
 * not creep.
 * <p>
 * It is closed as a person closes it, through the display's window manager, so
 * the page sends what it holds, such as the last of what the person did in it,
 * before the application stops.
 *
 * @author Daniel Sagenschneider
 */
public class ApplicationWindow implements Application.Window {

	/**
	 * Place and size of the window on the display.
	 *
	 * @param x      Left.
	 * @param y      Top.
	 * @param width  Width.
	 * @param height Height.
	 */
	public record Geometry(int x, int y, int width, int height) {
	}

	/**
	 * xpra display the person sees, started by <code>officeassistant-start</code>.
	 */
	static final String DISPLAY = ":100";

	/**
	 * Class of the window, by which it is found on the display.
	 */
	static final String WINDOW_CLASS = "OfficeAssistantApplication";

	/**
	 * Size of the window the first time it opens.
	 */
	private static final String FIRST_SIZE = "1280,900";

	/**
	 * Longest to wait for the window to show, to learn where it opened.
	 */
	private static final long SHOW_MILLIS = 15_000;

	/**
	 * A window of the display, as <code>xwininfo -root -tree</code> lists it,
	 * ending with its size and its place on the display.
	 */
	private static final Pattern LISTED = Pattern
			.compile("(\\d+)x(\\d+)[+-]-?\\d+[+-]-?\\d+\\s+\\+?(-?\\d+)\\+?(-?\\d+)\\s*$");

	/**
	 * Finds the application's window in what <code>xwininfo -root -tree</code>
	 * lists: the largest of its class, as Chromium also has small hidden ones.
	 *
	 * @param tree What is listed.
	 * @return {@link Geometry}, or <code>null</code> if not shown.
	 */
	static Geometry find(String tree) {
		Geometry largest = null;
		for (String line : tree.split("\n")) {
			if (!line.contains("\"" + WINDOW_CLASS + "\")")) {
				continue;
			}
			Matcher matcher = LISTED.matcher(line);
			if (!matcher.find()) {
				continue;
			}
			Geometry geometry = new Geometry(Integer.parseInt(matcher.group(3)), Integer.parseInt(matcher.group(4)),
					Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)));
			if ((geometry.width() > 50) && (geometry.height() > 50) && ((largest == null)
					|| (geometry.width() * geometry.height() > largest.width() * largest.height()))) {
				largest = geometry;
			}
		}
		return largest;
	}

	/**
	 * Obtains the hash of a certificate's public key, by which Chromium trusts
	 * it alone.
	 *
	 * @param certificate Certificate, in PEM.
	 * @return Base 64 of the SHA 256 of its public key.
	 * @throws Exception If fails to read it.
	 */
	static String publicKeyHash(Path certificate) throws Exception {
		try (InputStream input = Files.newInputStream(certificate)) {
			byte[] key = CertificateFactory.getInstance("X.509").generateCertificate(input).getPublicKey()
					.getEncoded();
			return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(key));
		}
	}

	/**
	 * Folder of the window's own profile.
	 */
	private final Path profile;

	/**
	 * Browser while open, or <code>null</code>.
	 */
	private Process browser = null;

	/**
	 * Where the window was when last closed, or <code>null</code>.
	 */
	private Geometry was = null;

	/**
	 * Where the window was last asked to open, or <code>null</code>.
	 */
	private Geometry asked = null;

	/**
	 * Difference between where the window opens and where it is asked to.
	 */
	private int offsetX = 0, offsetY = 0;

	/**
	 * Number of the window opened, so learning where one opened ignores an
	 * earlier one.
	 */
	private long opened = 0;

	/**
	 * Instantiate, with the profile in the person's settings.
	 */
	public ApplicationWindow() {
		this(Path.of(System.getProperty("user.home"), ".config", "officeassistant", "application"));
	}

	/**
	 * Instantiate.
	 *
	 * @param profile Folder of the window's own profile.
	 */
	ApplicationWindow(Path profile) {
		this.profile = profile;
	}

	/**
	 * Obtains the command opening the window.
	 *
	 * @param address Address of the application.
	 * @param trusted Hash of the public key trusted, or <code>null</code>.
	 * @param at      Where to open it, or <code>null</code> for the first time.
	 * @return Command.
	 */
	List<String> command(String address, String trusted, Geometry at) {
		List<String> command = new ArrayList<>(List.of("chromium", "--no-sandbox", "--test-type",
				"--disable-dev-shm-usage", "--disable-gpu", "--no-first-run", "--no-default-browser-check",
				"--password-store=basic", "--class=" + WINDOW_CLASS, "--user-data-dir=" + this.profile));
		if (trusted != null) {
			command.add("--ignore-certificate-errors-spki-list=" + trusted);
		}
		if (at != null) {
			command.add("--window-position=" + at.x() + "," + at.y());
			command.add("--window-size=" + at.width() + "," + at.height());
		} else {
			command.add("--window-size=" + FIRST_SIZE);
		}
		command.add("--app=" + address);
		return command;
	}

	@Override
	public synchronized void open(String address, Path certificate) {
		this.close();
		String trusted = null;
		if (certificate != null) {
			try {
				trusted = publicKeyHash(certificate);
			} catch (Exception ex) {
				System.err.println("The application's certificate could not be read");
			}
		}
		Geometry at = (this.was == null) ? null
				: new Geometry(this.was.x() + this.offsetX, this.was.y() + this.offsetY, this.was.width(),
						this.was.height());
		try {
			// A browser stopped without closing leaves its lock in the profile
			Files.createDirectories(this.profile);
			for (String lock : List.of("SingletonLock", "SingletonCookie", "SingletonSocket")) {
				Files.deleteIfExists(this.profile.resolve(lock));
			}
			ProcessBuilder builder = new ProcessBuilder(this.command(address, trusted, at))
					.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
			builder.environment().put("DISPLAY", DISPLAY);
			this.browser = builder.start();
		} catch (IOException ex) {
			System.err.println("The application's window could not be opened");
			return;
		}
		this.asked = at;
		long number = ++this.opened;
		if (at != null) {
			Thread learn = new Thread(() -> this.learn(number), "Placing the application's window");
			learn.setDaemon(true);
			learn.start();
		}
	}

	/**
	 * Learns where the window opened, against where it was asked to, so the
	 * next is asked to open where it was.
	 */
	private void learn(long number) {
		long end = System.currentTimeMillis() + SHOW_MILLIS;
		while (System.currentTimeMillis() < end) {
			Geometry shown = shown();
			synchronized (this) {
				if ((number != this.opened) || (this.browser == null)) {
					return;
				}
				if ((shown != null) && (this.was != null)) {
					this.offsetX += this.was.x() - shown.x();
					this.offsetY += this.was.y() - shown.y();
					return;
				}
			}
			try {
				Thread.sleep(250);
			} catch (InterruptedException ex) {
				return;
			}
		}
	}

	@Override
	public synchronized void close() {
		Process closing = this.browser;
		this.browser = null;
		if (closing == null) {
			return;
		}
		Geometry shown = shown();
		if (shown != null) {
			this.was = shown;
		}
		List<ProcessHandle> started = closing.descendants().toList();
		try {
			// Closed as a person closes it, so the page is told it is left
			ProcessBuilder builder = new ProcessBuilder("wmctrl", "-x", "-c", WINDOW_CLASS)
					.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
			builder.environment().put("DISPLAY", DISPLAY);
			builder.start().waitFor(5, TimeUnit.SECONDS);
			if (!closing.waitFor(5, TimeUnit.SECONDS)) {
				closing.destroy();
				if (!closing.waitFor(5, TimeUnit.SECONDS)) {
					closing.destroyForcibly();
				}
			}
		} catch (IOException ex) {
			closing.destroyForcibly(); // no window manager to ask
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		for (ProcessHandle left : started) {
			left.destroyForcibly();
		}
	}

	/**
	 * Obtains where the window is shown on the display.
	 *
	 * @return {@link Geometry}, or <code>null</code> if not shown.
	 */
	private static Geometry shown() {
		try {
			ProcessBuilder builder = new ProcessBuilder("xwininfo", "-root", "-tree").redirectErrorStream(true);
			builder.environment().put("DISPLAY", DISPLAY);
			Process process = builder.start();
			String tree = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			process.waitFor(5, TimeUnit.SECONDS);
			return find(tree);
		} catch (IOException ex) {
			return null;
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return null;
		}
	}

}
