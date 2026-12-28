package net.officefloor.assistant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import net.officefloor.build.mcp.Maven;
import net.officefloor.build.mcp.OfficeBuildTools;
import net.officefloor.build.mcp.PasswordPage;

/**
 * <p>
 * The person's application, run for them to try in a window of its own. It
 * keeps running while the AI works, as the person left it, so the AI sees and
 * works its window. Changing its code changes nothing that runs, so it runs
 * until the AI first builds it, when OfficeBuild's MCP server stops it. Its
 * window is then closed, showing the person it is being built. Once the AI's
 * turn ends, it is started again with what was built, or left running if
 * nothing was.
 * <p>
 * OfficeBuild's MCP server runs it, with its <code>run</code> and
 * <code>stop</code> tools, so it runs as the AI and a developer run it.
 * <p>
 * The window is there whenever there is something to show, so the person sees
 * the windows appear on their screen from the start. Until there is an
 * application to try, such as while a new project's questions are asked, it
 * shows a {@link Notice} that the application will be shown in a window like
 * it. When the application can not start, it shows one asking for it to be
 * fixed. A notice closes as a build starts, as the application's window does,
 * so the application's window comes next.
 *
 * @author Daniel Sagenschneider
 */
public class Application {

	/**
	 * What the window says while there is no application to show.
	 */
	public enum Notice {

		/**
		 * The application is still to be built, and will be shown in a window
		 * like this.
		 */
		WAITING,

		/**
		 * The application could not start, so needs fixing.
		 */
		FAILED
	}

	/**
	 * State of the application.
	 */
	public enum State {
		STOPPED, STARTING, RUNNING, FAILED
	}

	/**
	 * What the page is told of the application.
	 *
	 * @param state  {@link State}, in lower case.
	 * @param reason Fixed reason it failed, such as <code>build_failed</code>,
	 *               or <code>null</code>.
	 */
	public record View(String state, String reason) {
	}

	/**
	 * Outcome of running the application.
	 *
	 * @param status      Fixed status: <code>running</code>,
	 *                    <code>stopped</code> when stopped before it started, or
	 *                    the reason it failed.
	 * @param address     Address of the application, when running.
	 * @param certificate Certificate of the application, when running.
	 */
	public record Started(String status, String address, Path certificate) {
	}

	/**
	 * Runs and stops the application.
	 */
	public interface Runner {

		/**
		 * Runs the application, stopping it first if running, and returns once it
		 * runs or fails.
		 *
		 * @param trying What is tried.
		 * @return {@link Started}.
		 */
		Started run(Change.Trying trying);

		/**
		 * Stops the application, including a run still starting.
		 */
		void stop();

		/**
		 * Indicates whether the application still answers at its address, as it
		 * stops when built.
		 *
		 * @param address Address of the application.
		 * @return <code>true</code> if it answers.
		 */
		default boolean isAnswering(String address) {
			try {
				java.net.URI uri = java.net.URI.create(address);
				int port = (uri.getPort() > 0) ? uri.getPort() : ("https".equals(uri.getScheme()) ? 443 : 80);
				try (java.net.Socket socket = new java.net.Socket()) {
					socket.connect(new java.net.InetSocketAddress(uri.getHost(), port), 1000);
					return true;
				}
			} catch (Exception ex) {
				return false;
			}
		}
	}

	/**
	 * The window showing the application.
	 */
	public interface Window {

		/**
		 * Opens the window, where it last was.
		 *
		 * @param address     Address of the application.
		 * @param certificate Certificate of the application, the only one trusted.
		 */
		void open(String address, Path certificate);

		/**
		 * Shows a notice in the window, where it last was, in place of the
		 * application.
		 *
		 * @param notice {@link Notice}.
		 */
		void notice(Notice notice);

		/**
		 * Closes the window, keeping where it was.
		 */
		void close();

		/**
		 * Brings the window, if open, in front of the person's other windows.
		 */
		default void raise() {
		}

		/**
		 * Indicates whether the window is still open, as the person may close it,
		 * and it can not open before the display is there.
		 *
		 * @return <code>true</code> if open.
		 */
		default boolean isOpen() {
			return true;
		}

		/**
		 * Indicates whether the window shows a page of the application, loaded,
		 * so its tools can act on it.
		 *
		 * @param address Address of the application.
		 * @return <code>true</code> if it shows it.
		 */
		default boolean isShowing(String address) {
			return true;
		}
	}

	/**
	 * Reason given when the MCP server could not be reached.
	 */
	static final String UNAVAILABLE = "unavailable";

	/**
	 * Port of OfficeBuild's MCP server, in the container.
	 */
	private static final int MCP_PORT = 7879;

	/**
	 * Longest a run takes, building included.
	 */
	private static final Duration RUN_TIMEOUT = Duration.ofMinutes(15);

	/**
	 * Longest a check takes, building and every test included.
	 */
	private static final Duration CHECK_TIMEOUT = Duration.ofMinutes(30);

	/**
	 * How often a running application is checked to still answer.
	 */
	static Duration watchInterval = Duration.ofSeconds(1);

	private static Application singleton = null;

	/**
	 * Obtains the application of the project worked on.
	 *
	 * @return {@link Application}.
	 */
	public static synchronized Application get() {
		if (singleton == null) {
			singleton = new Application(mcpRunner(MCP_PORT), new ApplicationWindow());
		}
		return singleton;
	}

	/**
	 * Specifies the {@link Application} the web server uses, for testing.
	 *
	 * @param application {@link Application}.
	 */
	static synchronized void use(Application application) {
		singleton = application;
	}

	/**
	 * Obtains the {@link Runner} calling OfficeBuild's MCP server.
	 *
	 * @param port Port of the MCP server.
	 * @return {@link Runner}.
	 */
	static Runner mcpRunner(int port) {
		return new Runner() {

			private Map<String, Object> call(String tool, Map<String, Object> arguments) throws Exception {
				return callTool(port, tool, arguments, RUN_TIMEOUT);
			}

			@Override
			public Started run(Change.Trying trying) {
				Map<String, Object> arguments = new LinkedHashMap<>();
				arguments.put("change", trying.change());
				arguments.put("prompt", trying.prompt());
				if (trying.startedFrom() != null) {
					arguments.put("startedFrom", trying.startedFrom());
				}
				try {
					Map<String, Object> details = this.call("run", arguments);
					Object status = details.get("status");
					if (!"running".equals(status) && !"stopped".equals(status)) {
						// Kept in the container's log, so why it failed can be found
						System.err.println("The application did not start: " + status + ": " + details.get("message"));
					}
					Object address = details.get("address");
					Object certificate = details.get("certificate");
					return new Started((status instanceof String text) ? text : "application_not_started",
							(address instanceof String text) ? text : null,
							(certificate instanceof String text) ? Path.of(text) : null);
				} catch (Exception ex) {
					System.err.println("The application could not be run, as OfficeBuild's MCP server did not answer: " + ex);
					return new Started(UNAVAILABLE, null, null);
				}
			}

			@Override
			public void stop() {
				try {
					this.call("stop", Map.of());
				} catch (Exception ex) {
					// Not running, as the MCP server is not
				}
			}
		};
	}

	/**
	 * Reads a map of a tool's details.
	 *
	 * @return The map, or <code>null</code> when not one.
	 */
	private static Map<String, Object> details(Object value) {
		if (!(value instanceof Map<?, ?> map)) {
			return null;
		}
		Map<String, Object> read = new LinkedHashMap<>();
		map.forEach((key, each) -> read.put(String.valueOf(key), each));
		return read;
	}

	/**
	 * Calls a tool of OfficeBuild's MCP server. A client is made for each call,
	 * so a stop is never held behind a run.
	 *
	 * @param port      Port of the MCP server.
	 * @param tool      Tool.
	 * @param arguments Arguments.
	 * @param timeout   Longest the tool may take.
	 * @return The tool's details, such as its <code>status</code>.
	 * @throws Exception If the MCP server did not answer.
	 */
	static Map<String, Object> callTool(int port, String tool, Map<String, Object> arguments, Duration timeout)
			throws Exception {
		try (McpSyncClient client = McpClient
				.sync(HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port).build())
				.requestTimeout(timeout).build()) {
			client.initialize();
			McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(tool, arguments));
			Object details = result.structuredContent();
			if (details instanceof Map<?, ?> map) {
				Map<String, Object> read = new LinkedHashMap<>();
				map.forEach((key, value) -> read.put(String.valueOf(key), value));
				return read;
			}
			// No answer, such as the tool failing, so only why it says, for the log
			StringBuilder said = new StringBuilder();
			if (result.content() != null) {
				for (McpSchema.Content content : result.content()) {
					if (content instanceof McpSchema.TextContent text) {
						said.append(text.text());
					}
				}
			}
			return said.isEmpty() ? Map.of() : Map.of("message", said.toString());
		}
	}

	/**
	 * Checks the application with OfficeBuild's <code>check</code>, as the
	 * release run judges each stage: every component built and every test run,
	 * then the quality of the code if asked.
	 *
	 * @param isQuality Whether to check the quality of the code.
	 * @param since     Commit the lines changed since are measured, or
	 *                  <code>null</code> to not measure.
	 * @return Fixed status: <code>checked</code>, <code>quality_failed</code>,
	 *         else <code>check_failed</code>, with how much of the change the
	 *         tests ran when measured.
	 */
	public static Release.Checked check(boolean isQuality, String since) {
		try {
			Map<String, Object> arguments = new LinkedHashMap<>();
			arguments.put("quality", isQuality);
			if (since != null) {
				arguments.put("since", since);
			}
			Map<String, Object> answer = callTool(MCP_PORT, "check", arguments, CHECK_TIMEOUT);
			Object status = answer.get("status");
			if ("checked".equals(status) || "quality_failed".equals(status)) {
				Map<String, Object> coverage = null;
				if (answer.get("coverage") instanceof Map<?, ?> measured) {
					coverage = new LinkedHashMap<>();
					for (Map.Entry<?, ?> entry : measured.entrySet()) {
						coverage.put(String.valueOf(entry.getKey()), entry.getValue());
					}
				}
				return new Release.Checked((String) status, coverage, details(answer.get("security")));
			}
			System.err.println("The application did not pass its check: " + status);
			return Release.Checked.of("check_failed");
		} catch (Exception ex) {
			System.err.println("The application could not be checked, as OfficeBuild's MCP server did not answer: " + ex);
			return Release.Checked.of("check_failed");
		}
	}

	/**
	 * Checks the tests as they are now against the code of an earlier commit,
	 * with OfficeBuild's <code>check</code> given <code>before</code>, so the
	 * release run sees whether they test the change.
	 *
	 * @param before Commit holding the code before the change.
	 * @return Fixed status: <code>checked</code> when every test passed there,
	 *         <code>check_failed</code> when one failed, else
	 *         <code>not_checked</code>.
	 */
	public static String checkBefore(String before) {
		try {
			Object status = callTool(MCP_PORT, "check", Map.of("before", before), CHECK_TIMEOUT).get("status");
			return ("checked".equals(status) || "check_failed".equals(status)) ? (String) status : "not_checked";
		} catch (Exception ex) {
			System.err.println("The tests could not be checked against the code before the change, as OfficeBuild's"
					+ " MCP server did not answer: " + ex);
			return "not_checked";
		}
	}

	/**
	 * Checks the project's migrations can be applied while the code that is
	 * live keeps running, with OfficeBuild, in a folder of its own.
	 *
	 * @param folder  Folder of the project.
	 * @param live    Commit of the code that is live.
	 * @param history File of the migrations applied to the database that is
	 *                live.
	 * @return {@link Release.Schema}.
	 */
	public static Release.Schema checkSchema(Path folder, String live, Path history) {
		try (PasswordPage passwords = new PasswordPage()) {
			OfficeBuildTools.Outcome outcome = new OfficeBuildTools(folder, Maven.installed(), passwords)
					.checkSchema(live, history, (message) -> System.out.println("Checking the migrations: " + message));
			Object status = outcome.getDetails().get("status");
			return new Release.Schema((status == null) ? Release.SCHEMA_NOT_CHECKED : String.valueOf(status),
					outcome.isSuccess() ? null : outcome.getMessage());
		} catch (Exception ex) {
			System.err.println("The migrations could not be checked against the code that is live: " + ex);
			return new Release.Schema(Release.SCHEMA_NOT_CHECKED, null);
		}
	}

	/**
	 * {@link Runner}.
	 */
	private final Runner runner;

	/**
	 * {@link Window}.
	 */
	private final Window window;

	/**
	 * {@link State}.
	 */
	private State state = State.STOPPED;

	/**
	 * Reason it failed, or <code>null</code>.
	 */
	private String reason = null;

	/**
	 * Number of the latest start or stop, so a start that finishes after a stop
	 * is ignored.
	 */
	private long latest = 0;

	/**
	 * Version of the application started, or <code>null</code> when not known.
	 */
	private String version = null;

	/**
	 * What is being started, or <code>null</code>.
	 */
	private Change.Trying startingFor = null;

	/**
	 * {@link Notice} the window shows, or <code>null</code>.
	 */
	private Notice notice = null;

	/**
	 * Address of the application running, or <code>null</code>.
	 */
	private String address = null;

	/**
	 * Certificate of the application running, or <code>null</code>.
	 */
	private Path certificate = null;

	/**
	 * Instantiate.
	 *
	 * @param runner {@link Runner}.
	 * @param window {@link Window}.
	 */
	public Application(Runner runner, Window window) {
		this.runner = runner;
		this.window = window;
	}

	/**
	 * Obtains what the page is told.
	 *
	 * @return {@link View}.
	 */
	public synchronized View view() {
		return new View(this.state.name().toLowerCase(Locale.ROOT), this.reason);
	}

	/**
	 * Obtains the messages the application running sent people, caught on this
	 * computer.
	 *
	 * @return Messages, newest first, or <code>null</code> when it is not
	 *         running, or can send none.
	 * @throws IOException If fails to read them.
	 */
	public tools.jackson.databind.JsonNode messages() throws IOException {
		String address;
		Path certificate;
		synchronized (this) {
			if (this.state != State.RUNNING) {
				return null;
			}
			address = this.address;
			certificate = this.certificate;
		}
		return LocalMessages.read(address, certificate);
	}

	/**
	 * Starts the application in the background, then opens its window.
	 *
	 * @param trying What is tried, or <code>null</code> when there is nothing
	 *               to try yet, such as a new project.
	 */
	public void start(Change.Trying trying) {
		this.start(trying, null);
	}

	/**
	 * <p>
	 * Starts the application in the background, then opens its window.
	 * <p>
	 * Left running if its version is the one running, as nothing was changed or
	 * built, so it stays as the person, and the AI, left it. What the person
	 * does then still belongs to the prompt it was started for.
	 *
	 * @param trying  What is tried, or <code>null</code> when there is nothing
	 *                to try yet, such as a new project.
	 * @param version Version of the application, as committed, or
	 *                <code>null</code> when not known, so it is started again.
	 */
	public void start(Change.Trying trying, String version) {
		if (trying == null) {
			synchronized (this) {
				if ((this.state != State.STARTING) && (this.state != State.RUNNING) && (this.notice != Notice.WAITING)) {
					// Nothing to try yet, so the window says it will show it
					this.notice = Notice.WAITING;
					this.window.notice(Notice.WAITING);
				}
			}
			return;
		}
		// Running as it was only while it still answers, as starting OfficeBuild's
		// MCP server again stops the application it ran
		String runningAt;
		synchronized (this) {
			runningAt = ((this.state == State.RUNNING) && (version != null) && version.equals(this.version))
					? this.address
					: null;
		}
		boolean isStillRunning = (runningAt != null) && this.runner.isAnswering(runningAt);
		long number;
		synchronized (this) {
			if ((this.state == State.STARTING) && trying.equals(this.startingFor)) {
				// Already starting, with what the turn left, such as when the
				// project is renamed as the turn ends
				return;
			}
			if (isStillRunning && (this.state == State.RUNNING) && version.equals(this.version)) {
				// Nothing was changed or built in the turn, so it runs as the
				// person, and the AI, left it
				return;
			}
			this.version = version;
			number = ++this.latest;
			this.state = State.STARTING;
			this.reason = null;
			this.startingFor = trying;
			this.closeNotice();
		}
		Thread thread = new Thread(() -> {
			Started started;
			try {
				started = this.runner.run(trying);
			} catch (RuntimeException ex) {
				started = new Started("application_not_started", null, null);
			}
			synchronized (this) {
				if (number != this.latest) {
					return; // stopped, or started again, meanwhile
				}
				if ("running".equals(started.status()) && (started.address() != null)) {
					this.state = State.RUNNING;
					this.address = started.address();
					this.certificate = started.certificate();
					this.window.open(started.address(), started.certificate());
					this.watch(number, started.address());
				} else if ("stopped".equals(started.status())) {
					this.state = State.STOPPED;
				} else {
					this.state = State.FAILED;
					this.reason = started.status();
					this.notice = Notice.FAILED;
					this.window.notice(Notice.FAILED);
				}
			}
		}, "Starting the application");
		thread.setDaemon(true);
		thread.start();
	}

	/**
	 * <p>
	 * The AI started the application itself, with OfficeBuild's
	 * <code>run</code>, during its turn. Its window opens on it once it answers,
	 * so the AI sees and works it, and the person sees it too.
	 * <p>
	 * OfficeBuild describes it in <code>run.json</code> once it runs, with its
	 * certificate beside it. Its version is not known, so it is started again
	 * once the turn ends, as what is tried.
	 *
	 * @param runFolder Folder where OfficeBuild describes the run.
	 */
	public void runByAi(Path runFolder) {
		long since = System.currentTimeMillis() - 1000; // file times are coarse
		long number;
		synchronized (this) {
			if (this.state == State.STARTING) {
				return; // OfficeAssistant is starting it, so opens its window
			}
			// Takes over from the run before, which the run stops, even if not yet
			// seen to stop as it was built
			number = ++this.latest;
			if (this.state == State.RUNNING) {
				this.state = State.STOPPED;
				this.window.close();
			}
			System.err.println("The AI runs the application, so its window opens once it answers");
		}
		Thread thread = new Thread(() -> {
			long until = System.nanoTime() + RUN_TIMEOUT.toNanos();
			while (System.nanoTime() < until) {
				try {
					Thread.sleep(watchInterval.toMillis());
				} catch (InterruptedException ex) {
					return;
				}
				synchronized (this) {
					if (number != this.latest) {
						System.err.println("The application the AI ran is left to OfficeAssistant, which "
								+ ((this.state == State.STOPPED) ? "stopped" : "started") + " it");
						return; // started or stopped by OfficeAssistant meanwhile
					}
				}
				String address = ranAddress(runFolder.resolve(RUN_FILE), since);
				if ((address == null) || !this.runner.isAnswering(address)) {
					continue;
				}
				synchronized (this) {
					if (number != this.latest) {
						return;
					}
					long running = ++this.latest;
					this.state = State.RUNNING;
					this.reason = null;
					this.version = null;
					this.notice = null;
					this.address = address;
					this.certificate = runFolder.resolve(CERTIFICATE_FILE);
					this.window.open(address, this.certificate);
					this.watch(running, address);
				}
				return;
			}
			System.err.println("The application the AI ran did not answer, so its window is not opened");
		}, "Showing the application the AI ran");
		thread.setDaemon(true);
		thread.start();
	}

	/**
	 * Name of the file where OfficeBuild describes the running application.
	 */
	static final String RUN_FILE = "run.json";

	/**
	 * Name of the application's certificate, beside {@link #RUN_FILE}.
	 */
	static final String CERTIFICATE_FILE = "certificate.pem";

	/**
	 * Reads the address of an application described as running since a time.
	 *
	 * @return Address, or <code>null</code> when not yet described since.
	 */
	static String ranAddress(Path runFile, long since) {
		try {
			if (!Files.isRegularFile(runFile) || (Files.getLastModifiedTime(runFile).toMillis() < since)) {
				return null;
			}
			String address = new tools.jackson.databind.ObjectMapper().readTree(Files.readString(runFile))
					.path("address").asString("");
			return address.startsWith("https://localhost:") ? address : null;
		} catch (IOException | RuntimeException ex) {
			return null; // still being written
		}
	}

	/**
	 * Waits while the application starts, then while its window opens on it,
	 * so the window's tools can act on it at once.
	 *
	 * @param timeout Longest to wait.
	 * @return <code>true</code> if it is running.
	 * @throws InterruptedException If interrupted waiting.
	 */
	public boolean awaitStarted(Duration timeout) throws InterruptedException {
		long until = System.nanoTime() + timeout.toNanos();
		String address;
		for (;;) {
			synchronized (this) {
				if (this.state != State.STARTING) {
					if (this.state != State.RUNNING) {
						return false;
					}
					address = this.address;
					break;
				}
			}
			if (System.nanoTime() >= until) {
				return false;
			}
			Thread.sleep(250);
		}
		while (!this.window.isShowing(address) && (System.nanoTime() < until)) {
			synchronized (this) {
				if (this.state != State.RUNNING) {
					return false;
				}
			}
			Thread.sleep(250);
		}
		return true;
	}

	/**
	 * Watches the running application, closing its window once it no longer
	 * answers, as when OfficeBuild's MCP server stops it to build.
	 *
	 * @param number  Number of the start.
	 * @param address Address of the application.
	 */
	private void watch(long number, String address) {
		Thread thread = new Thread(() -> {
			int missed = 0;
			while (missed < 2) { // twice, so never on a moment's delay
				try {
					Thread.sleep(watchInterval.toMillis());
				} catch (InterruptedException ex) {
					return;
				}
				synchronized (this) {
					if ((number != this.latest) || (this.state != State.RUNNING)) {
						return; // stopped, or started again, meanwhile
					}
				}
				missed = this.runner.isAnswering(address) ? 0 : (missed + 1);
			}
			synchronized (this) {
				if ((number == this.latest) && (this.state == State.RUNNING)) {
					this.latest++;
					this.state = State.STOPPED;
					this.window.close();
				}
			}
		}, "Watching the application");
		thread.setDaemon(true);
		thread.start();
	}

	/**
	 * A build has started, as the AI builds or checks the application. A notice
	 * closes, as the application's window does once its application stops to be
	 * built, so the person sees it is being built.
	 * <p>
	 * The build also stops one still starting, so it is started again as the turn
	 * ends, rather than taken as already starting.
	 */
	public synchronized void building() {
		this.startingFor = null;
		this.closeNotice();
	}

	/**
	 * The person's screen connected to the display, so what the window is to
	 * show is shown, placed on their screen. It may have opened before the
	 * display was there, or been closed by the person. While starting, the
	 * application's window opens once it runs.
	 */
	public synchronized void displayConnected() {
		if (this.notice != null) {
			this.window.notice(this.notice);
		} else if (this.state == State.RUNNING) {
			if ((this.address != null) && !this.window.isOpen()) {
				this.window.open(this.address, this.certificate);
			}
		} else if (this.state == State.STOPPED) {
			// Nothing to try yet, such as while the first project is set up
			this.notice = Notice.WAITING;
			this.window.notice(Notice.WAITING);
		}
	}

	/**
	 * The person asked to see the window, so it is brought in front if open, or
	 * opens on what it is to show. While starting, it opens once the
	 * application runs.
	 */
	public synchronized void showWindow() {
		if (this.window.isOpen()) {
			this.window.raise();
		} else {
			this.displayConnected();
		}
	}

	/**
	 * Closes the notice, if one is shown.
	 */
	private void closeNotice() {
		if (this.notice != null) {
			this.notice = null;
			this.window.close();
		}
	}

	/**
	 * Closes the window and stops the application, including one still
	 * starting. Returns once stopped, so a start after it is never stopped by
	 * it.
	 */
	public void stop() {
		boolean isRunning;
		synchronized (this) {
			this.latest++;
			isRunning = (this.state == State.STARTING) || (this.state == State.RUNNING);
			this.state = State.STOPPED;
			this.reason = null;
			this.notice = null;
			this.window.close();
		}
		if (isRunning) {
			this.runner.stop();
		}
	}

}
