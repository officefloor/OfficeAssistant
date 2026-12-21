package net.officefloor.assistant;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

/**
 * <p>
 * Runs OfficeBuild's MCP server for the AI container, in the project the
 * person works on, starting it again when that changes.
 * <p>
 * While the person prototypes, it serves prototyping, where the tests never
 * run, so each change is tried quickly. While releasing, it runs the tests and
 * offers <code>check</code>. So it is started again as a release starts and
 * ends.
 * <p>
 * OfficeBuild provides the MCP server. OfficeAssistant only starts it, as it
 * works in one project at a time.
 *
 * @author Daniel Sagenschneider
 */
public class McpProcess implements Projects.McpFolder {

	/**
	 * Environment variable naming the command that starts OfficeBuild's MCP
	 * server, set in the image. Without it, no MCP server is started, such as
	 * in tests.
	 */
	public static final String COMMAND_ENVIRONMENT_VARIABLE = "OFFICEASSISTANT_MCP_COMMAND";

	/**
	 * Port the MCP server listens on, on the Docker network.
	 */
	public static final int PORT = 7879;

	/**
	 * Longest to wait for the MCP server to stop, so its port is free.
	 */
	private static final long STOP_SECONDS = 10;

	/**
	 * Longest the MCP server is given to stop by itself, as it stops the
	 * application it runs first, which may take its Maven 30 seconds.
	 */
	private static final long STOPPING_SECONDS = 45;

	/**
	 * Longest to wait for the MCP server to answer, once started.
	 */
	private static final Duration START_TIMEOUT = Duration.ofSeconds(60);

	/**
	 * Time between checks that the MCP server answers.
	 */
	private static final long CHECK_MILLIS = 100;

	/**
	 * Obtains the MCP server, as configured.
	 *
	 * @return {@link Projects.McpFolder}.
	 */
	public static Projects.McpFolder of() {
		String command = System.getenv(COMMAND_ENVIRONMENT_VARIABLE);
		if ((command == null) || command.isBlank()) {
			return (folder) -> {
				// No MCP server, such as in tests
			};
		}
		McpProcess process = new McpProcess(command);
		Runtime.getRuntime().addShutdownHook(new Thread(process::stop));
		return process;
	}

	/**
	 * Command starting OfficeBuild's MCP server.
	 */
	private final String command;

	/**
	 * Running MCP server, or <code>null</code>.
	 */
	private Process process = null;

	/**
	 * Folder of the project the MCP server works in, or <code>null</code>.
	 */
	private Path folder = null;

	/**
	 * Whether the MCP server serves releasing, else prototyping.
	 */
	private boolean releasing = false;

	/**
	 * Each command started, for testing.
	 */
	final List<List<String>> started = new java.util.concurrent.CopyOnWriteArrayList<>();

	/**
	 * Longest to wait for the MCP server to answer, shortened for testing.
	 */
	Duration startTimeout = START_TIMEOUT;

	/**
	 * Instantiate.
	 *
	 * @param command Command starting OfficeBuild's MCP server.
	 */
	McpProcess(String command) {
		this.command = command;
	}

	/**
	 * Obtains the command to start the MCP server in the folder.
	 *
	 * @param folder      Folder of the project.
	 * @param isReleasing Whether to serve releasing, else prototyping.
	 * @return Command.
	 */
	List<String> command(Path folder, boolean isReleasing) {
		List<String> command = new java.util.ArrayList<>(List.of(this.command, "--http", String.valueOf(PORT),
				"--window", ApplicationWindow.DEBUGGING_ADDRESS, "--requests",
				folder.toAbsolutePath().resolve(Release.WORK_FOLDER).resolve(Release.REQUESTS_FILE).toString(),
				// How far the tests have got, shown in the conversation as they run
				"--tests", TestsLogic.FOLDER.toString(),
				// The account's costs, as last read, so the AI never asks AWS
				"--costs", AwsCosts.file(Path.of(System.getProperty("user.home"))).toString(),
				// OfficeAssistant deploys, as the person presses, never the AI
				"--without-aws"));
		if (isReleasing) {
			// What is live, as read from AWS as the release started, so the AI is
			// told the migrations it must keep. Prototyping is told from live.json.
			command.add("--history");
			command.add(folder.toAbsolutePath().resolve(Release.WORK_FOLDER).resolve(Release.HISTORY_FILE).toString());
		} else {
			command.add("--prototyping");
		}
		command.add(folder.toAbsolutePath().toString());
		return command;
	}

	/**
	 * Indicates whether a project is being released, as Git shows, so the MCP
	 * server serves releasing.
	 *
	 * @param folder Folder of the project.
	 * @return <code>true</code> while releasing, or paused releasing.
	 */
	static boolean isReleasing(Path folder) {
		try {
			Git git = new Git(folder);
			Release.Reached reached = git.isRepository() ? Release.reached(git) : null;
			// Final review makes fixes as prototyping does
			return (reached != null) && (reached.stage() != Release.Stage.REVIEW)
					&& (reached.stage() != Release.Stage.READY);
		} catch (Git.GitException ex) {
			return false;
		}
	}

	/**
	 * <p>
	 * Starts the MCP server in the folder, returning once it answers.
	 * <p>
	 * The project is shown as ready once this returns, so the AI can build in it
	 * from the first prompt.
	 */
	@Override
	public synchronized void workIn(Path folder) {
		this.start(folder, isReleasing(folder));
	}

	/**
	 * Starts the MCP server again only when it is to serve the other of
	 * prototyping and releasing, or another project.
	 */
	@Override
	public synchronized void serve(Path folder, boolean isReleasing) {
		if (folder.equals(this.folder) && (isReleasing == this.releasing) && (this.process != null)
				&& this.process.isAlive()) {
			return;
		}
		this.start(folder, isReleasing);
	}

	/**
	 * Stops the MCP server, as its project is deleted. It is started again in
	 * the next project worked on.
	 */
	@Override
	public synchronized void leave() {
		this.stop();
		this.folder = null;
	}

	/**
	 * Starts the MCP server in the folder, returning once it answers.
	 */
	private void start(Path folder, boolean isReleasing) {
		this.stop();
		this.folder = folder;
		this.releasing = isReleasing;
		List<String> command = this.command(folder, isReleasing);
		this.started.add(command);
		Process started;
		try {
			started = new ProcessBuilder(command).inheritIO().start();
		} catch (IOException ex) {
			System.err.println("OfficeBuild's MCP server could not be started");
			this.process = null;
			return;
		}
		this.process = started;
		if (!awaitListening(PORT, this.startTimeout, started::isAlive)) {
			System.err.println("OfficeBuild's MCP server did not answer");
		}
	}

	/**
	 * Waits until a server listens on the port of this computer.
	 *
	 * @param port    Port.
	 * @param timeout Longest to wait.
	 * @param alive   Whether the server is still running. Waiting stops once it
	 *                is not.
	 * @return <code>true</code> once the server listens, or <code>false</code> if
	 *         it stopped or did not listen in time.
	 */
	static boolean awaitListening(int port, Duration timeout, BooleanSupplier alive) {
		long end = System.nanoTime() + timeout.toNanos();
		while (alive.getAsBoolean()) {
			try (Socket socket = new Socket()) {
				socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), (int) CHECK_MILLIS);
				return true;
			} catch (IOException ex) {
				// Not listening yet
			}
			if (System.nanoTime() - end > 0) {
				return false;
			}
			try {
				Thread.sleep(CHECK_MILLIS);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return false;
			}
		}
		return false;
	}

	/**
	 * Stops the MCP server, with all it started, such as the application it
	 * runs, waiting until their ports are free, so the next run can start.
	 */
	synchronized void stop() {
		Process running = this.process;
		this.process = null;
		if ((running == null) || !running.isAlive()) {
			return;
		}
		// Known before it stops, as once ended they are no longer its own
		List<ProcessHandle> started = running.descendants().toList();
		running.destroy();
		try {
			if (!running.waitFor(STOPPING_SECONDS, TimeUnit.SECONDS)) {
				running.destroyForcibly().waitFor(STOP_SECONDS, TimeUnit.SECONDS);
			}
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		// Anything it did not stop, such as when stopped forcibly part way
		for (ProcessHandle left : started) {
			if (left.isAlive()) {
				System.err.println("OfficeBuild's MCP server left a process running, so it is stopped");
				left.destroyForcibly();
			}
		}
		for (ProcessHandle left : started) {
			try {
				left.onExit().get(STOP_SECONDS, TimeUnit.SECONDS);
			} catch (ExecutionException | TimeoutException ex) {
				// Ended as far as can be waited for
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return;
			}
		}
	}

}
