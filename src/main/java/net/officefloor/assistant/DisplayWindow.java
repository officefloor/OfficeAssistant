package net.officefloor.assistant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <p>
 * A window of Chromium on the xpra display the person sees, with a profile of
 * its own, listening for remote debugging on <code>127.0.0.1</code> inside the
 * container only, so Playwright's MCP server attaches to it.
 * <p>
 * The first time, it opens in the middle of the person's main screen, large
 * enough to use. It is scaled as the person's desktop scales, which xpra knows
 * but Chromium is not told, so it is not small on a screen of many pixels.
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
 * a page sends what it holds before the browser stops.
 *
 * @author Daniel Sagenschneider
 */
public class DisplayWindow {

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
	 * Finds a window in what <code>xwininfo -root -tree</code> lists: the
	 * largest of its class, as Chromium also has small hidden ones.
	 *
	 * @param tree        What is listed.
	 * @param windowClass Class of the window.
	 * @return {@link Geometry}, or <code>null</code> if not shown.
	 */
	static Geometry find(String tree, String windowClass) {
		Geometry largest = null;
		for (String line : tree.split("\n")) {
			if (!line.contains("\"" + windowClass + "\")")) {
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
	 * Folder of the window's own profile.
	 */
	protected final Path profile;

	/**
	 * Class of the window, by which it is found on the display.
	 */
	private final String windowClass;

	/**
	 * Port the browser listens on for remote debugging.
	 */
	private final int debuggingPort;

	/**
	 * Name of the window, in what is logged.
	 */
	private final String name;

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
	 * Instantiate.
	 *
	 * @param profile       Folder of the window's own profile.
	 * @param windowClass   Class of the window, by which it is found on the
	 *                      display.
	 * @param debuggingPort Port the browser listens on for remote debugging, or
	 *                      <code>0</code> for none, so nothing can drive it.
	 * @param name          Name of the window, in what is logged, such as
	 *                      <code>The application's window</code>.
	 */
	DisplayWindow(Path profile, String windowClass, int debuggingPort, String name) {
		this.profile = profile;
		this.windowClass = windowClass;
		this.debuggingPort = debuggingPort;
		this.name = name;
	}

	/**
	 * Obtains the remote debugging address of the browser.
	 *
	 * @return Address, such as <code>http://127.0.0.1:9222</code>.
	 */
	String getDebuggingAddress() {
		return "http://127.0.0.1:" + this.debuggingPort;
	}

	/**
	 * Obtains the command opening the window.
	 *
	 * @param options Options of this window, such as the certificate trusted.
	 * @param target  What it opens, such as <code>--app=</code> and an address.
	 * @param at      Where to open it, in the display's pixels, or
	 *                <code>null</code> for the first time.
	 * @param screen  Person's main screen, or <code>null</code> if not known.
	 * @param display Display's size, or <code>null</code> if not known.
	 * @return Command.
	 */
	List<String> command(List<String> options, String target, Geometry at, Screen screen, Geometry display) {
		List<String> command = new ArrayList<>(List.of("chromium", "--no-sandbox", "--test-type",
				"--disable-dev-shm-usage", "--disable-gpu", "--no-first-run", "--no-default-browser-check",
				"--password-store=basic", "--class=" + this.windowClass, "--user-data-dir=" + this.profile));
		if (this.debuggingPort > 0) {
			command.addAll(List.of("--remote-debugging-address=127.0.0.1", "--remote-debugging-port=" + this.debuggingPort));
		}
		command.addAll(options);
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
		command.add(target);
		return command;
	}

	/**
	 * Indicates whether the window is open, as the person may close it.
	 *
	 * @return <code>true</code> if open.
	 */
	public synchronized boolean isOpen() {
		return (this.browser != null) && this.browser.isAlive();
	}

	/**
	 * Opens the window, where it last was, closing it first if open.
	 *
	 * @param options Options of this window, such as the certificate trusted.
	 * @param target  What it opens, such as <code>--app=</code> and an address.
	 */
	protected synchronized void show(List<String> options, String target) {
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
			this.prepareProfile();
			ProcessBuilder builder = new ProcessBuilder(this.command(options, target, at, screen(display), display))
					.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
			builder.environment().put("DISPLAY", DISPLAY);
			this.browser = builder.start();
		} catch (IOException ex) {
			System.err.println(this.name + " could not be opened");
			return;
		}
		Process shown = this.browser;
		shown.onExit().thenRun(() -> {
			// Closed by OfficeAssistant, or another opened, it is no longer this one
			boolean isPerson;
			synchronized (this) {
				isPerson = (this.browser == shown);
			}
			if (isPerson) {
				this.closedByPerson();
			}
		});
		this.asked = at;
		long number = ++this.opened;
		// Moved inside the display, so where it opens says nothing of its frame
		if ((at != null) && at.equals(fit(at, display))) {
			Thread learn = new Thread(() -> this.learn(number), "Placing " + this.name);
			learn.setDaemon(true);
			learn.start();
		}
	}

	/**
	 * Prepares the window's profile, as its browser is about to start, so is not
	 * using it.
	 *
	 * @throws IOException If fails to prepare it.
	 */
	protected void prepareProfile() throws IOException {
		// As Chromium has it
	}

	/**
	 * The person closed the window, or its browser ended by itself.
	 */
	protected void closedByPerson() {
		// Nothing more to do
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

	/**
	 * Brings the window in front of the person's other windows, if open, as the
	 * person asks for it.
	 */
	public synchronized void raise() {
		if (!this.isOpen()) {
			return;
		}
		try {
			ProcessBuilder builder = new ProcessBuilder("wmctrl", "-x", "-a", this.windowClass)
					.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
			builder.environment().put("DISPLAY", DISPLAY);
			builder.start().waitFor(5, TimeUnit.SECONDS);
		} catch (IOException ex) {
			// No window manager to ask, so left where it is
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	/**
	 * Closes the window, keeping where it was.
	 */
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
			ProcessBuilder builder = new ProcessBuilder("wmctrl", "-x", "-c", this.windowClass)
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
	 * Obtains the file keeping the scale the person's page shows at.
	 *
	 * @return {@link Path}.
	 */
	private static Path scaleFile() {
		return Path.of(System.getProperty("user.home"), ".config", "officeassistant", "scale");
	}

	/**
	 * Keeps the scale the person's own browser shows OfficeAssistant's page at,
	 * its <code>devicePixelRatio</code>, as the scale of their desktop. The
	 * xpra client can not say it, as it works in the screen's own pixels, so
	 * tells the display a scale of one. Kept, so windows opened as
	 * OfficeAssistant starts again, before the page says, are scaled too.
	 *
	 * @param scale Scale.
	 */
	public static void setPageScale(double scale) {
		setPageScale(scaleFile(), scale);
	}

	/**
	 * Keeps the scale the person's page shows at.
	 *
	 * @param file  File keeping it.
	 * @param scale Scale.
	 */
	static void setPageScale(Path file, double scale) {
		double rounded = roundScale(scale);
		if (rounded <= 0) {
			return;
		}
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, String.valueOf(rounded), StandardCharsets.UTF_8);
		} catch (IOException ex) {
			System.err.println("The page's scale could not be kept");
		}
	}

	/**
	 * Obtains the scale the person's page shows at.
	 *
	 * @param file File keeping it.
	 * @return Scale, or <code>0</code> if the page has not said.
	 */
	static double getPageScale(Path file) {
		try {
			return Files.isRegularFile(file) ? roundScale(Double.parseDouble(Files.readString(file).trim())) : 0;
		} catch (IOException | NumberFormatException ex) {
			return 0;
		}
	}

	/**
	 * Rounds a scale to two places, as a desktop may scale by thirds, such as
	 * 167%, between one and four.
	 *
	 * @param scale Scale.
	 * @return Scale, or <code>0</code> if not a scale.
	 */
	static double roundScale(double scale) {
		if (!(scale > 0) || Double.isInfinite(scale)) {
			return 0;
		}
		return Math.min(4, Math.max(1, Math.round(scale * 100) / 100.0));
	}

	/**
	 * Scales the screen as the person's page shows, when it has said.
	 *
	 * @param screen    {@link Screen}, or <code>null</code> if not known.
	 * @param pageScale Scale of the page, or <code>0</code> if not known.
	 * @return {@link Screen}.
	 */
	static Screen scaled(Screen screen, double pageScale) {
		return (screen == null) || (pageScale <= 0) ? screen : new Screen(screen.workarea(), pageScale);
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
			return scaled(screen(info, display), getPageScale(scaleFile()));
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
	private Geometry shown() {
		try {
			ProcessBuilder builder = new ProcessBuilder("xwininfo", "-root", "-tree").redirectErrorStream(true);
			builder.environment().put("DISPLAY", DISPLAY);
			Process process = builder.start();
			String tree = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			process.waitFor(5, TimeUnit.SECONDS);
			return find(tree, this.windowClass);
		} catch (IOException ex) {
			return null;
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return null;
		}
	}

}
