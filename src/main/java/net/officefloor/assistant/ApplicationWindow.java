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
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <p>
 * The application's window: Chromium with a profile of its own, on the xpra
 * display the person sees, trusting only the application's own certificate.
 * <p>
 * The first time, it opens in the middle of the person's main screen, large
 * enough to use, over OfficeAssistant's page, as the person mostly listens to
 * the assistant then. It is scaled as the person's desktop scales, which xpra
 * knows but Chromium is not told, so it is not small on a screen of many
 * pixels.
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
	 * The person's main screen, as their xpra client tells the display.
	 *
	 * @param workarea Area free for windows, such as below the desktop's bar, in
	 *                 the display's pixels.
	 * @param scale    Scale the person's desktop shows things at.
	 */
	public record Screen(Geometry workarea, double scale) {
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
	 * Port the window's browser listens on for remote debugging, on
	 * <code>127.0.0.1</code> inside the container only, never published.
	 * Playwright's MCP server attaches to it, so the AI sees and works the window.
	 */
	static final int DEBUGGING_PORT = 9222;

	/**
	 * Remote debugging address of the window's browser, given to OfficeBuild's
	 * MCP server.
	 */
	static final String DEBUGGING_ADDRESS = "http://127.0.0.1:" + DEBUGGING_PORT;

	/**
	 * Size of the window the first time it opens, when the person's screen is
	 * not known.
	 */
	private static final String FIRST_SIZE = "1280,900";

	/**
	 * Share of the main screen's width the window takes the first time it opens.
	 */
	private static final double FIRST_WIDTH = 0.7;

	/**
	 * Share of the main screen's height the window takes the first time it opens.
	 */
	private static final double FIRST_HEIGHT = 0.85;

	/**
	 * Dots per inch shown at a scale of one.
	 */
	private static final double DPI = 96;

	/**
	 * A setting, as <code>xpra info</code> lists it.
	 */
	private static final Pattern SETTING = Pattern.compile("^([^=\\s]+)=(.*)$");

	/**
	 * An area, as <code>xpra info</code> gives it.
	 */
	private static final Pattern AREA = Pattern
			.compile("^\\(\\s*(-?\\d+),\\s*(-?\\d+),\\s*(\\d+),\\s*(\\d+)\\s*\\)$");

	/**
	 * A monitor's setting, as <code>xpra info</code> lists it.
	 */
	private static final Pattern MONITOR = Pattern.compile("^client\\.0\\.monitors\\.(\\d+)\\.(\\w+)$");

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
	 * Finds the person's main screen in what <code>xpra info</code> lists: the
	 * area free for windows on the primary monitor, or the first if none is
	 * primary, and the scale from the dots per inch xpra gives the display.
	 *
	 * @param info What is listed.
	 * @return {@link Screen}, or <code>null</code> if no client is attached.
	 */
	static Screen screen(String info) {
		Map<Integer, Geometry> workareas = new TreeMap<>();
		Integer primary = null;
		double dpi = 0;
		for (String line : info.split("\n")) {
			Matcher setting = SETTING.matcher(line.trim());
			if (!setting.matches()) {
				continue;
			}
			String name = setting.group(1);
			String value = setting.group(2).trim();
			if ("display.dpi.value".equals(name)) {
				try {
					dpi = Double.parseDouble(value);
				} catch (NumberFormatException ex) {
					dpi = 0;
				}
				continue;
			}
			Matcher monitor = MONITOR.matcher(name);
			if (!monitor.matches()) {
				continue;
			}
			int number = Integer.parseInt(monitor.group(1));
			switch (monitor.group(2)) {
			case "workarea" -> {
				Matcher area = AREA.matcher(value);
				if (area.matches() && (Integer.parseInt(area.group(3)) > 0) && (Integer.parseInt(area.group(4)) > 0)) {
					workareas.put(number, new Geometry(Integer.parseInt(area.group(1)),
							Integer.parseInt(area.group(2)), Integer.parseInt(area.group(3)),
							Integer.parseInt(area.group(4))));
				}
			}
			case "primary" -> {
				if ("True".equalsIgnoreCase(value)) {
					primary = number;
				}
			}
			default -> {
			}
			}
		}
		Geometry workarea = ((primary != null) && workareas.containsKey(primary)) ? workareas.get(primary)
				: workareas.values().stream().findFirst().orElse(null);
		if (workarea == null) {
			return null;
		}
		// To the nearest quarter, as desktops scale, and never smaller
		double scale = Math.max(1, Math.round(dpi / DPI * 4) / 4.0);
		return new Screen(workarea, scale);
	}

	/**
	 * Obtains where the window opens the first time: in the middle of the
	 * screen, large enough to use.
	 *
	 * @param screen {@link Screen}.
	 * @return {@link Geometry}, in the display's pixels.
	 */
	static Geometry first(Screen screen) {
		Geometry area = screen.workarea();
		int width = (int) Math.round(area.width() * FIRST_WIDTH);
		int height = (int) Math.round(area.height() * FIRST_HEIGHT);
		return new Geometry(area.x() + ((area.width() - width) / 2), area.y() + ((area.height() - height) / 2),
				width, height);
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
	 * @param at      Where to open it, in the display's pixels, or
	 *                <code>null</code> for the first time.
	 * @param screen  Person's main screen, or <code>null</code> if not known.
	 * @return Command.
	 */
	List<String> command(String address, String trusted, Geometry at, Screen screen) {
		List<String> command = new ArrayList<>(List.of("chromium", "--no-sandbox", "--test-type",
				"--disable-dev-shm-usage", "--disable-gpu", "--no-first-run", "--no-default-browser-check",
				"--password-store=basic", "--class=" + WINDOW_CLASS, "--user-data-dir=" + this.profile,
				"--remote-debugging-address=127.0.0.1", "--remote-debugging-port=" + DEBUGGING_PORT));
		if (trusted != null) {
			command.add("--ignore-certificate-errors-spki-list=" + trusted);
		}
		if ((at == null) && (screen != null)) {
			at = first(screen);
		}
		double scale = (screen != null) ? screen.scale() : 1;
		if (scale != 1) {
			command.add("--force-device-scale-factor="
					+ ((scale == Math.rint(scale)) ? String.valueOf((int) scale) : String.valueOf(scale)));
		}
		if (at != null) {
			// Chromium is given its place and size in its scaled pixels
			command.add("--window-position=" + Math.round(at.x() / scale) + "," + Math.round(at.y() / scale));
			command.add("--window-size=" + Math.round(at.width() / scale) + "," + Math.round(at.height() / scale));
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
			ProcessBuilder builder = new ProcessBuilder(this.command(address, trusted, at, screen()))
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
	 * Obtains the person's main screen, from the display's xpra server.
	 *
	 * @return {@link Screen}, or <code>null</code> if not known.
	 */
	private static Screen screen() {
		try {
			Process process = new ProcessBuilder("xpra", "info", DISPLAY).redirectErrorStream(true).start();
			String info = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			process.waitFor(5, TimeUnit.SECONDS);
			return screen(info);
		} catch (IOException ex) {
			return null;
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return null;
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
