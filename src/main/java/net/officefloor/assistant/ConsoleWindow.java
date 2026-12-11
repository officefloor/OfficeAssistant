package net.officefloor.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 * The AWS console window: a headless browser where the AI looks at the
 * person's AWS account while looking into a problem with them, such as the
 * release pipeline failing to be set up. It is never shown, so the person sees
 * only their own AWS window, where they make the changes the AI directs.
 * <p>
 * It is signed in with the read only role, <code>officebuild-investigate</code>,
 * so the AI never changes the account.
 * <p>
 * It may be used while the person is connected to AWS. It starts only when the
 * AI first uses it, signing in again each hour, so no browser runs unless
 * needed. It stops as the person disconnects. Its profile
 * is its own, apart from the web window and the AWS window, and is removed as
 * it stops, so no sign in is kept.
 *
 * @author Daniel Sagenschneider
 */
public class ConsoleWindow {

	/**
	 * Port the browser listens on for remote debugging, on
	 * <code>127.0.0.1</code> inside the container only, never published.
	 */
	static final int DEBUGGING_PORT = 9224;

	/**
	 * Size of the page, as a person's screen, so the console lays out as they
	 * see it.
	 */
	static final String WINDOW_SIZE = "1440,900";

	/**
	 * Longest waited for the browser to listen once started.
	 */
	static long listenMillis = 20_000;

	/**
	 * How long a sign in is used, before signing in again, as the role's
	 * session lasts an hour.
	 */
	static final long SIGN_IN_MILLIS = 50L * 60 * 1000;

	/**
	 * Obtains an address signing in to the AWS console, read only.
	 */
	@FunctionalInterface
	public interface SignIn {

		/**
		 * Obtains the address signing in, opening a page of the console.
		 *
		 * @param page Page of the console to open.
		 * @return Address signing in. Never logged.
		 * @throws IOException If fails to sign in.
		 */
		String signIn(String page) throws IOException;
	}

	/**
	 * Singleton used by the web server.
	 */
	private static ConsoleWindow singleton = null;

	/**
	 * Obtains the AWS console window.
	 *
	 * @return {@link ConsoleWindow}.
	 */
	public static synchronized ConsoleWindow get() {
		if (singleton == null) {
			singleton = new ConsoleWindow(
					Path.of(System.getProperty("user.home"), ".config", "officeassistant", "console"));
			Runtime.getRuntime().addShutdownHook(new Thread(singleton::end, "Stop the AWS console window"));
		}
		return singleton;
	}

	/**
	 * Folder of the browser's own profile.
	 */
	private final Path profile;

	/**
	 * The browser, while running.
	 */
	private Process browser = null;

	/**
	 * Signs in, once readied, or <code>null</code>.
	 */
	private volatile SignIn signIn = null;

	/**
	 * Indicates whether the AI may use the window, such as while connected to
	 * AWS.
	 */
	private volatile java.util.function.BooleanSupplier available = () -> false;

	/**
	 * Page the window opens on.
	 */
	private volatile String page = HOME;

	/**
	 * When the browser last signed in.
	 */
	private long signedIn = 0;

	/**
	 * The AWS console's home.
	 */
	static final String HOME = "https://console.aws.amazon.com/";

	/**
	 * Instantiate.
	 *
	 * @param profile Folder of the browser's own profile.
	 */
	ConsoleWindow(Path profile) {
		this.profile = profile;
	}

	/**
	 * Obtains the remote debugging address of the browser.
	 *
	 * @return Address.
	 */
	String getDebuggingAddress() {
		return "http://127.0.0.1:" + DEBUGGING_PORT;
	}

	/**
	 * Obtains the command starting the browser, headless.
	 *
	 * @param target Address it opens.
	 * @return Command.
	 */
	List<String> command(String target) {
		return List.of("chromium", "--headless=new", "--no-sandbox", "--test-type", "--disable-dev-shm-usage",
				"--disable-gpu", "--no-first-run", "--no-default-browser-check", "--password-store=basic",
				"--user-data-dir=" + this.profile, "--remote-debugging-address=127.0.0.1",
				"--remote-debugging-port=" + DEBUGGING_PORT, "--window-size=" + WINDOW_SIZE, target);
	}

	/**
	 * Indicates whether the AI may use the window: readied, and connected to
	 * AWS.
	 *
	 * @return <code>true</code> if it may.
	 */
	public boolean isReady() {
		boolean ready = (this.signIn != null) && this.available.getAsBoolean();
		if (!ready && this.isOpen()) {
			this.end(); // the person disconnected, so its sign in goes too
		}
		return ready;
	}

	/**
	 * Indicates whether the browser runs.
	 *
	 * @return <code>true</code> if running.
	 */
	public synchronized boolean isOpen() {
		return (this.browser != null) && this.browser.isAlive();
	}

	/**
	 * Readies the window, so it signs in when the AI first uses it.
	 *
	 * @param available Indicates whether the AI may use it, such as while
	 *                  connected to AWS.
	 * @param signIn    {@link SignIn}.
	 */
	public void ready(java.util.function.BooleanSupplier available, SignIn signIn) {
		this.available = available;
		this.signIn = signIn;
	}

	/**
	 * Sets the page the window opens on, such as the release pipeline's stack.
	 * A browser already running is left where the AI has it.
	 *
	 * @param page Page of the AWS console.
	 */
	public void openOn(String page) {
		this.page = (page != null) ? page : HOME;
	}

	/**
	 * Starts the browser, signed in, if not running or its sign in is near its
	 * end.
	 *
	 * @return <code>true</code> if running and listening.
	 */
	public boolean open() {
		SignIn signIn = this.signIn;
		if ((signIn == null) || !this.isReady()) {
			return false;
		}
		synchronized (this) {
			if (!this.isOpen() || (System.currentTimeMillis() - this.signedIn > SIGN_IN_MILLIS)) {
				this.stop();
				String address;
				try {
					address = signIn.signIn(this.page);
				} catch (IOException | RuntimeException ex) {
					System.err.println("The AWS console window could not sign in: " + ex.getMessage());
					return false;
				}
				this.start(address);
				this.signedIn = System.currentTimeMillis();
			}
		}
		return this.awaitListening();
	}

	/**
	 * Stops the browser, as the person disconnects or OfficeAssistant stops,
	 * removing its sign in. It signs in again when next used.
	 */
	public void end() {
		this.page = HOME;
		synchronized (this) {
			this.stop();
		}
	}

	/**
	 * Starts the browser.
	 */
	private void start(String target) {
		try {
			Files.createDirectories(this.profile);
			for (String lock : List.of("SingletonLock", "SingletonCookie", "SingletonSocket")) {
				Files.deleteIfExists(this.profile.resolve(lock));
			}
			this.browser = new ProcessBuilder(this.command(target)).redirectErrorStream(true)
					.redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
		} catch (IOException ex) {
			System.err.println("The AWS console window could not be started");
		}
	}

	/**
	 * Stops the browser, and removes its profile, so no sign in is kept.
	 */
	private void stop() {
		Process stopping = this.browser;
		this.browser = null;
		if (stopping != null) {
			List<ProcessHandle> started = stopping.descendants().toList();
			stopping.destroy();
			try {
				if (!stopping.waitFor(5, TimeUnit.SECONDS)) {
					stopping.destroyForcibly();
				}
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			for (ProcessHandle left : started) {
				left.destroyForcibly();
			}
		}
		try {
			if (Files.isDirectory(this.profile)) {
				try (var paths = Files.walk(this.profile)) {
					for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
						Files.deleteIfExists(path);
					}
				}
			}
		} catch (IOException ex) {
			System.err.println("The AWS console window's profile could not be removed");
		}
	}

	/**
	 * Waits until the browser listens, so Playwright can attach to it.
	 */
	private boolean awaitListening() {
		long until = System.currentTimeMillis() + listenMillis;
		while (System.currentTimeMillis() < until) {
			if (!this.isOpen()) {
				return false;
			}
			if (this.isListening()) {
				return true;
			}
			try {
				Thread.sleep(200);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return false;
			}
		}
		return false;
	}

	/**
	 * Indicates whether the browser listens for remote debugging.
	 */
	private boolean isListening() {
		try {
			HttpURLConnection connection = (HttpURLConnection) URI.create(this.getDebuggingAddress() + "/json/version")
					.toURL().openConnection();
			connection.setConnectTimeout(1000);
			connection.setReadTimeout(1000);
			try (InputStream answer = connection.getInputStream()) {
				answer.readAllBytes();
				return true;
			} finally {
				connection.disconnect();
			}
		} catch (IOException | RuntimeException ex) {
			return false;
		}
	}

}
