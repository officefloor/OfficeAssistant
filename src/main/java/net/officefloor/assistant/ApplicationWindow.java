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
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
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
 * It always opens inside the display, as clicks and menus work only there. The
 * person's screens can reach past it, such as a laptop below a 4K screen, as
 * the display holds a fixed amount of memory. Then the window opens on a
 * screen inside the display, or is moved inside it.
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
	 * The display's width or height, as <code>xwininfo -root</code> lists it.
	 */
	private static final Pattern SIZE = Pattern.compile("^\\s*(Width|Height):\\s*(\\d+)\\s*$");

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
	 * Finds the display's size in what <code>xwininfo -root</code> lists.
	 *
	 * @param root What is listed.
	 * @return {@link Geometry}, or <code>null</code> if not listed.
	 */
	static Geometry display(String root) {
		int width = 0, height = 0;
		for (String line : root.split("\n")) {
			Matcher size = SIZE.matcher(line);
			if (size.matches()) {
				if ("Width".equals(size.group(1))) {
					width = Integer.parseInt(size.group(2));
				} else {
					height = Integer.parseInt(size.group(2));
				}
			}
		}
		return ((width > 0) && (height > 0)) ? new Geometry(0, 0, width, height) : null;
	}

	/**
	 * Indicates if an area lies wholly inside another.
	 *
	 * @param area    Area.
	 * @param display Area it is to lie inside.
	 * @return <code>true</code> if inside.
	 */
	private static boolean inside(Geometry area, Geometry display) {
		return (area.x() >= display.x()) && (area.y() >= display.y())
				&& (area.x() + area.width() <= display.x() + display.width())
				&& (area.y() + area.height() <= display.y() + display.height());
	}

	/**
	 * Obtains a place for the window inside the display: no larger than it, and
	 * moved the least to lie inside it.
	 *
	 * @param at      Where the window would open, in the display's pixels.
	 * @param display Display's size, or <code>null</code> if not known.
	 * @return {@link Geometry} inside the display.
	 */
	static Geometry fit(Geometry at, Geometry display) {
		if (display == null) {
			return at;
		}
		int width = Math.min(at.width(), display.width());
		int height = Math.min(at.height(), display.height());
		int x = Math.max(display.x(), Math.min(at.x(), display.x() + display.width() - width));
		int y = Math.max(display.y(), Math.min(at.y(), display.y() + display.height() - height));
		return new Geometry(x, y, width, height);
	}

	/**
	 * Finds the person's main screen in what <code>xpra info</code> lists: the
	 * area free for windows on the primary monitor, or the first if none is
	 * primary, and the scale from the dots per inch xpra gives the display.
	 * Monitors inside the display are chosen before those reaching past it, as
	 * clicks and menus work only inside it.
	 *
	 * @param info    What is listed.
	 * @param display Display's size, or <code>null</code> if not known.
	 * @return {@link Screen}, or <code>null</code> if no client is attached.
	 */
	static Screen screen(String info, Geometry display) {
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
		if ((workarea != null) && (display != null) && !inside(workarea, display)) {
			workarea = workareas.values().stream().filter((area) -> inside(area, display)).findFirst()
					.orElse(workarea);
		}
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
	 * Obtains the folder of the project worked on, or <code>null</code>, for its
	 * seed users.
	 */
	private final Supplier<Path> project;

	/**
	 * Folder of the {@link SignInList} the window loads, or <code>null</code>
	 * when there is none, such as for a notice.
	 */
	private Path signInList = null;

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
		this(Path.of(System.getProperty("user.home"), ".config", "officeassistant", "application"),
				() -> Projects.get().activeFolder());
	}

	/**
	 * Instantiate, with no project.
	 *
	 * @param profile Folder of the window's own profile.
	 */
	ApplicationWindow(Path profile) {
		this(profile, () -> null);
	}

	/**
	 * Instantiate.
	 *
	 * @param profile Folder of the window's own profile.
	 * @param project Obtains the folder of the project worked on, or
	 *                <code>null</code>, for its seed users.
	 */
	ApplicationWindow(Path profile, Supplier<Path> project) {
		this.profile = profile;
		this.project = project;
	}

	/**
	 * Obtains the command opening the window.
	 *
	 * @param address Address of the application.
	 * @param trusted Hash of the public key trusted, or <code>null</code>.
	 * @param at      Where to open it, in the display's pixels, or
	 *                <code>null</code> for the first time.
	 * @param screen  Person's main screen, or <code>null</code> if not known.
	 * @param display Display's size, or <code>null</code> if not known.
	 * @return Command.
	 */
	List<String> command(String address, String trusted, Geometry at, Screen screen, Geometry display) {
		List<String> command = new ArrayList<>(List.of("chromium", "--no-sandbox", "--test-type",
				"--disable-dev-shm-usage", "--disable-gpu", "--no-first-run", "--no-default-browser-check",
				"--password-store=basic", "--class=" + WINDOW_CLASS, "--user-data-dir=" + this.profile,
				"--remote-debugging-address=127.0.0.1", "--remote-debugging-port=" + DEBUGGING_PORT));
		if (trusted != null) {
			command.add("--ignore-certificate-errors-spki-list=" + trusted);
		}
		if (this.signInList != null) {
			// Only the list of seed users, never another extension
			command.add("--load-extension=" + this.signInList);
			command.add("--disable-extensions-except=" + this.signInList);
		}
		if ((at == null) && (screen != null)) {
			at = first(screen);
		}
		if (at != null) {
			at = fit(at, display);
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

	/**
	 * Obtains the page of a notice.
	 *
	 * @param notice {@link Application.Notice}.
	 * @return HTML of the page.
	 */
	static String noticePage(Application.Notice notice) {
		String title, text;
		switch (notice) {
		case FAILED:
			title = "Your application has a problem";
			text = "Your application has technical issues, so it can not be shown. Please ask OfficeAssistant to fix it.";
			break;
		default:
			title = "Your application will be shown here";
			text = "Once your application is built, it will be shown in a window like this.";
			break;
		}
		return """
				<!doctype html>
				<html lang="en">
				<head>
				<meta charset="UTF-8">
				<title>%s</title>
				<style>
				:root { color-scheme: light dark; font-family: system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif; line-height: 1.5; }
				body { margin: 0; min-height: 100vh; display: grid; place-items: center; background: #f7f7f5; color: #1d1d1b; }
				main { text-align: center; padding: 2rem; max-width: 36rem; }
				h1 { font-size: 1.5rem; margin: 0 0 0.75rem; }
				p { margin: 0; color: #5f5f5a; font-size: 1.1rem; }
				@media (prefers-color-scheme: dark) { body { background: #161615; color: #ededea; } p { color: #a3a39c; } }
				</style>
				</head>
				<body><main><h1>%s</h1><p>%s</p></main></body>
				</html>
				""".formatted(title, title, text);
	}

	@Override
	public synchronized void notice(Application.Notice notice) {
		Path page = this.profile.resolveSibling("notice-" + notice.name().toLowerCase(Locale.ROOT) + ".html");
		try {
			Files.createDirectories(page.getParent());
			Files.writeString(page, noticePage(notice), StandardCharsets.UTF_8);
		} catch (IOException ex) {
			System.err.println("The application's window could not show its notice");
			return;
		}
		this.signInList = null;
		this.show(page.toUri().toString(), null);
	}

	@Override
	public boolean isShowing(String address) {
		if (!this.isOpen()) {
			return false;
		}
		try {
			java.net.HttpURLConnection connection = (java.net.HttpURLConnection) java.net.URI
					.create(DEBUGGING_ADDRESS + "/json/list").toURL().openConnection();
			connection.setConnectTimeout(1000);
			connection.setReadTimeout(1000);
			try (InputStream answer = connection.getInputStream()) {
				for (tools.jackson.databind.JsonNode page : new tools.jackson.databind.ObjectMapper()
						.readTree(answer.readAllBytes())) {
					String url = page.path("url").asString("");
					String title = page.path("title").asString("");
					// Loaded once it has its own title, not its address
					if ("page".equals(page.path("type").asString("")) && url.startsWith(address) && !title.isBlank()
							&& !url.contains(title)) {
						return true;
					}
				}
			} finally {
				connection.disconnect();
			}
		} catch (IOException | RuntimeException ex) {
			// Not yet listening
		}
		return false;
	}

	@Override
	public synchronized boolean isOpen() {
		return (this.browser != null) && this.browser.isAlive();
	}

	/**
	 * Writes out the {@link SignInList} of the project's seed users, which the
	 * window then loads, offering them as the person signs in.
	 *
	 * @param address Address of the application.
	 */
	synchronized void offerSeedUsers(String address) {
		Path list = this.profile.resolveSibling("signin-list");
		try {
			Path project;
			try {
				project = this.project.get();
			} catch (RuntimeException ex) {
				project = null;
			}
			this.signInList = SignInList.write(list, address, SignInList.read(project));
		} catch (IOException ex) {
			this.signInList = null;
			System.err.println("The application's seed users could not be offered in its window");
		}
	}

	@Override
	public synchronized void open(String address, Path certificate) {
		this.offerSeedUsers(address);
		String trusted = null;
		if (certificate != null) {
			try {
				trusted = publicKeyHash(certificate);
			} catch (Exception ex) {
				System.err.println("The application's certificate could not be read");
			}
		}
		this.show(address, trusted);
	}

	/**
	 * Shows an address in the window, where it last was.
	 *
	 * @param address Address.
	 * @param trusted Hash of the public key trusted, or <code>null</code>.
	 */
	private void show(String address, String trusted) {
		this.close();
		Geometry at = (this.was == null) ? null
				: new Geometry(this.was.x() + this.offsetX, this.was.y() + this.offsetY, this.was.width(),
						this.was.height());
		Geometry display = display();
		try {
			// A browser stopped without closing leaves its lock in the profile
			Files.createDirectories(this.profile);
			for (String lock : List.of("SingletonLock", "SingletonCookie", "SingletonSocket")) {
				Files.deleteIfExists(this.profile.resolve(lock));
			}
			ProcessBuilder builder = new ProcessBuilder(this.command(address, trusted, at, screen(display), display))
					.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
			builder.environment().put("DISPLAY", DISPLAY);
			this.browser = builder.start();
		} catch (IOException ex) {
			System.err.println("The application's window could not be opened");
			return;
		}
		this.asked = at;
		long number = ++this.opened;
		// Moved inside the display, so where it opens says nothing of its frame
		if ((at != null) && at.equals(fit(at, display))) {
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
	 * Obtains the display's size.
	 *
	 * @return {@link Geometry}, or <code>null</code> if not known.
	 */
	private static Geometry display() {
		try {
			ProcessBuilder builder = new ProcessBuilder("xwininfo", "-root").redirectErrorStream(true);
			builder.environment().put("DISPLAY", DISPLAY);
			Process process = builder.start();
			String root = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			process.waitFor(5, TimeUnit.SECONDS);
			return display(root);
		} catch (IOException ex) {
			return null;
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return null;
		}
	}

	/**
	 * Obtains the person's main screen, from the display's xpra server.
	 *
	 * @param display Display's size, or <code>null</code> if not known.
	 * @return {@link Screen}, or <code>null</code> if not known.
	 */
	private static Screen screen(Geometry display) {
		try {
			Process process = new ProcessBuilder("xpra", "info", DISPLAY).redirectErrorStream(true).start();
			String info = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			process.waitFor(5, TimeUnit.SECONDS);
			return screen(info, display);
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
