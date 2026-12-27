package net.officefloor.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * <p>
 * The web window: a {@link DisplayWindow} where the AI goes on the internet and
 * the person sees it go, such as to read the person's own site for its colours
 * and words.
 * <p>
 * It is a browser as the person knows one, with its address bar and tabs, as
 * the person uses it too. Its profile is in the person's settings folder, so
 * their sign ins survive a restart, a new image, and a change of AI.
 * <p>
 * It opens when the AI first uses it, or when the person asks for it, and stays
 * open until they close it.
 *
 * @author Daniel Sagenschneider
 */
public class WebWindow extends DisplayWindow {

	/**
	 * Class of the window, by which it is found on the display.
	 */
	static final String WINDOW_CLASS = "OfficeAssistantWeb";

	/**
	 * Port the window's browser listens on for remote debugging, on
	 * <code>127.0.0.1</code> inside the container only, never published.
	 */
	static final int DEBUGGING_PORT = 9223;

	/**
	 * Longest waited for the browser to listen once opened.
	 */
	static long listenMillis = 20_000;

	/**
	 * Singleton used by the web server.
	 */
	private static WebWindow singleton = null;

	/**
	 * Obtains the web window.
	 *
	 * @return {@link WebWindow}.
	 */
	public static synchronized WebWindow get() {
		if (singleton == null) {
			singleton = new WebWindow(Path.of(System.getProperty("user.home"), ".config", "officeassistant", "web"));

			// Closed as OfficeAssistant stops, as a person closes it, so the browser
			// writes what it holds, such as the person's sign ins, which it keeps
			// only a while before writing
			Runtime.getRuntime().addShutdownHook(new Thread(singleton::close, "Close the web window"));
		}
		return singleton;
	}

	/**
	 * Obtains the page the window opens on.
	 *
	 * @return HTML of the page.
	 */
	static String startPage() {
		return """
				<!doctype html>
				<html lang="en">
				<head>
				<meta charset="UTF-8">
				<title>Office Assistant's web window</title>
				<style>
				:root { color-scheme: light dark; font-family: system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif; line-height: 1.5; }
				body { margin: 0; min-height: 100vh; display: grid; place-items: center; background: #f7f7f5; color: #1d1d1b; }
				main { text-align: center; padding: 2rem; max-width: 36rem; }
				h1 { font-size: 1.5rem; margin: 0 0 0.75rem; }
				p { margin: 0 0 0.5rem; color: #5f5f5a; font-size: 1.1rem; }
				@media (prefers-color-scheme: dark) { body { background: #161615; color: #ededea; } p { color: #a3a39c; } }
				</style>
				</head>
				<body><main>
				<h1>Office Assistant's web window</h1>
				<p>Office Assistant looks at websites here, so you see what it sees.</p>
				<p>You can use it too. Type an address above, or ask Office Assistant to look at a site for you.</p>
				<p>Close it whenever you have finished.</p>
				</main></body>
				</html>
				""";
	}

	/**
	 * Instantiate.
	 *
	 * @param profile Folder of the window's own profile.
	 */
	WebWindow(Path profile) {
		super(profile, WINDOW_CLASS, DEBUGGING_PORT, "The web window");
	}

	/**
	 * Closed, the person has finished in it, so it is the AI's again.
	 */
	@Override
	protected void closedByPerson() {
		WebMcp.get().done();
	}

	/**
	 * Obtains the command opening the window, for the first time.
	 *
	 * @param page Address of the page it opens on.
	 * @return Command.
	 */
	List<String> command(String page) {
		return this.command(List.of(), page, null, null, null);
	}

	/**
	 * Opens the window, if not open, and waits until its browser listens, so
	 * Playwright can attach to it.
	 *
	 * @return <code>true</code> if open and listening.
	 */
	public boolean open() {
		synchronized (this) {
			if (!this.isOpen()) {
				Path page = this.profile.resolveSibling("web-start.html");
				try {
					Files.createDirectories(page.getParent());
					Files.writeString(page, startPage(), StandardCharsets.UTF_8);
				} catch (IOException ex) {
					System.err.println("The web window could not write its first page");
					return false;
				}
				this.show(List.of(), page.toUri().toString());
			}
		}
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
	 * Opens a page for the person, such as AWS's sign in, opening the window if
	 * not open, and brings it in front. The person then has the window, and the
	 * AI only sees it, until they close it or say they have finished, or it is
	 * handed back as what it was opened for is over.
	 *
	 * @param address Address of the page.
	 */
	public void openPage(String address) {
		WebMcp.get().gave();
		synchronized (this) {
			if (!this.isOpen()) {
				this.show(List.of(), address);
				return;
			}
		}
		try {
			ProcessBuilder builder = new ProcessBuilder(this.another(address)).redirectErrorStream(true)
					.redirectOutput(ProcessBuilder.Redirect.DISCARD);
			builder.environment().put("DISPLAY", DISPLAY);
			builder.start();
		} catch (IOException ex) {
			System.err.println("The web window could not open the page");
			return;
		}
		this.raise();
	}

	/**
	 * Obtains the command opening a page in the window while it is open, which
	 * the browser hands to the window already open.
	 *
	 * @param address Address of the page.
	 * @return Command.
	 */
	List<String> another(String address) {
		return List.of("chromium", "--no-sandbox", "--test-type", "--class=" + WINDOW_CLASS,
				"--user-data-dir=" + this.profile, address);
	}

	/**
	 * Indicates whether the browser listens for remote debugging.
	 *
	 * @return <code>true</code> if listening.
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
