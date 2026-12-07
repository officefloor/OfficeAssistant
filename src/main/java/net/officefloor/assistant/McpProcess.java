package net.officefloor.assistant;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * <p>
 * Runs OfficeBuild's MCP server for the AI container, in the project the
 * person works on, starting it again when that changes.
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
	 * @param folder Folder of the project.
	 * @return Command.
	 */
	List<String> command(Path folder) {
		return List.of(this.command, "--http", String.valueOf(PORT), "--window", ApplicationWindow.DEBUGGING_ADDRESS,
				"--requests",
				folder.toAbsolutePath().resolve(Release.WORK_FOLDER).resolve(Release.REQUESTS_FILE).toString(),
				folder.toAbsolutePath().toString());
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
		this.stop();
		Process started;
		try {
			started = new ProcessBuilder(this.command(folder)).inheritIO().start();
		} catch (IOException ex) {
			System.err.println("OfficeBuild's MCP server could not be started");
			this.process = null;
			return;
		}
		this.process = started;
		if (!awaitListening(PORT, START_TIMEOUT, started::isAlive)) {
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
	 * Stops the MCP server, waiting until its port is free.
	 */
	synchronized void stop() {
		Process running = this.process;
		this.process = null;
		if ((running == null) || !running.isAlive()) {
			return;
		}
		running.destroy();
		try {
			if (!running.waitFor(STOP_SECONDS, TimeUnit.SECONDS)) {
				running.destroyForcibly().waitFor(STOP_SECONDS, TimeUnit.SECONDS);
			}
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

}
