package net.officefloor.assistant;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

import net.officefloor.build.mcp.Maven;
import net.officefloor.build.mcp.OfficeBuildTools;
import net.officefloor.build.mcp.PasswordPage;
import net.officefloor.build.mcp.Project;

/**
 * <p>
 * Removes the application from the person's AWS account, as they press Remove
 * from AWS, so they can start again from a clean start, with OfficeBuild's
 * <code>destroy</code>, run by OfficeAssistant itself with the person's full
 * AWS session. Never through the AI, which can not start it.
 * <p>
 * First it lists what would be removed. Only once the person types the
 * application's name is it removed, its code in AWS too. Once removed, the
 * project is deleted from this computer, as {@link Projects#delete(String)},
 * so nothing is left of it. When some of it could not be removed, the project
 * is kept, and the person may ask for help, and the AI is told what was left
 * and AWS's reasons, to explain what to do.
 * <p>
 * Every answer is a state or a fixed status. The page chooses the words.
 *
 * @author Daniel Sagenschneider
 */
public class AwsRemoval {

	/**
	 * State of removing.
	 */
	public enum State {
		IDLE, LISTING, LISTED, NOTHING, REMOVING, REMOVED, FAILED, ADVISING
	}

	/**
	 * Status of a request answered at once.
	 */
	public static final String STARTED = "started";

	/**
	 * Already listing, removing or asking for help.
	 */
	public static final String BUSY = "busy";

	/**
	 * A release is running or paused, so nothing is removed under it.
	 */
	public static final String RELEASING = "releasing";

	/**
	 * Not connected to AWS.
	 */
	public static final String NOT_CONNECTED = Release.NOT_CONNECTED;

	/**
	 * No project open.
	 */
	public static final String NO_PROJECT = "no_project";

	/**
	 * Not listed, so there is nothing to confirm.
	 */
	public static final String NOT_LISTED = "not_listed";

	/**
	 * The name typed is not the application's.
	 */
	public static final String WRONG_NAME = "wrong_name";

	/**
	 * Nothing failed, so there is nothing to ask help with.
	 */
	public static final String NOT_FAILED = "not_failed";

	/**
	 * Failed, with no fixed status from OfficeBuild.
	 */
	public static final String FAILED = Release.FAILED;

	/**
	 * Runs OfficeBuild's <code>destroy</code>.
	 */
	public interface Destroy {

		/**
		 * Runs <code>destroy</code>.
		 *
		 * @param folder     Folder of the project.
		 * @param properties Build properties.
		 * @return Its answer, or <code>null</code> if it could not be run.
		 * @throws Exception If fails.
		 */
		Map<String, Object> destroy(Path folder, Map<String, String> properties) throws Exception;
	}

	/**
	 * Deletes the project from this computer, once removed from AWS.
	 */
	public interface Delete {

		/**
		 * Deletes the project.
		 *
		 * @param project Name of the project.
		 * @throws Exception If fails.
		 */
		void delete(String project) throws Exception;
	}

	/**
	 * What the page is shown.
	 *
	 * @param state       State.
	 * @param application Name of the application.
	 * @param found       What was found, each with its <code>kind</code>,
	 *                    <code>name</code> and <code>region</code>.
	 * @param left        What was not removed, as {@link #found}.
	 * @param failure     Fixed status of a failure, or <code>null</code>.
	 * @param advice      What the AI advised, or <code>null</code>.
	 */
	public record View(String state, String application, List<Map<String, String>> found,
			List<Map<String, String>> left, String failure, String advice) {
	}

	private static AwsRemoval singleton;

	/**
	 * Obtains the {@link AwsRemoval}.
	 *
	 * @return {@link AwsRemoval}.
	 */
	public static synchronized AwsRemoval get() {
		if (singleton == null) {
			singleton = new AwsRemoval(GoingLive::isAwsConnected, () -> Release.get().isRunning(),
					AwsRemoval::destroyWithOfficeBuild, AwsRemoval::deleteProject,
					new ReleaseAi(AiClient.getAiUrl()), (task) -> {
						Thread thread = new Thread(task, "Removing from AWS");
						thread.setDaemon(true);
						thread.start();
					});
		}
		return singleton;
	}

	private final BooleanSupplier connected;

	private final BooleanSupplier releasing;

	private final Destroy destroy;

	private final Delete delete;

	private final Release.Ai ai;

	private final Executor executor;

	private State state = State.IDLE;

	private Path folder;

	private String project;

	private String application;

	private List<Map<String, Object>> found = List.of();

	private List<Map<String, Object>> left = List.of();

	private String failure;

	private String advice;

	/**
	 * Instantiate.
	 *
	 * @param connected Whether connected to AWS.
	 * @param releasing Whether a release is running or paused.
	 * @param destroy   Runs OfficeBuild's <code>destroy</code>.
	 * @param delete    Deletes the project from this computer.
	 * @param ai        The AI, asked for help.
	 * @param executor  Runs each step in the background.
	 */
	public AwsRemoval(BooleanSupplier connected, BooleanSupplier releasing, Destroy destroy, Delete delete,
			Release.Ai ai, Executor executor) {
		this.connected = connected;
		this.releasing = releasing;
		this.destroy = destroy;
		this.delete = delete;
		this.ai = ai;
		this.executor = executor;
	}

	/**
	 * Indicates whether listing or removing, so no release starts under it.
	 *
	 * @return <code>true</code> if listing or removing.
	 */
	public synchronized boolean isRemoving() {
		return (this.state == State.LISTING) || (this.state == State.REMOVING);
	}

	/**
	 * Obtains what the page is shown.
	 *
	 * @return {@link View}.
	 */
	public synchronized View view() {
		return new View(this.state.name().toLowerCase(java.util.Locale.ROOT), this.application, shown(this.found),
				shown(this.left), this.failure, this.advice);
	}

	/**
	 * Lists what would be removed, as the person pressed Remove from AWS.
	 *
	 * @param folder  Folder of the project.
	 * @param project Name of the project.
	 * @return {@link #STARTED}, or why not.
	 */
	public synchronized String list(Path folder, String project) {
		String refused = this.refused(folder, project);
		if (refused != null) {
			return refused;
		}
		String application;
		try {
			application = Project.find(folder).getApplication();
		} catch (Exception ex) {
			return NO_PROJECT;
		}
		this.reset();
		this.folder = folder;
		this.project = project;
		this.application = application;
		this.state = State.LISTING;
		this.executor.execute(() -> {
			// The code's repository goes too, as the project leaves this computer
			Map<String, Object> answer = this.run(folder, Map.of("officebuild.deleteRepository", "true"));
			synchronized (this) {
				String status = status(answer);
				if ("confirm_needed".equals(status)) {
					this.found = parts(answer, "found");
					this.state = State.LISTED;
				} else if ("nothing_found".equals(status)) {
					this.state = State.NOTHING;
				} else {
					this.failed(answer);
				}
			}
		});
		return STARTED;
	}

	/**
	 * Removes what was listed, its code in AWS included, as the person typed the
	 * application's name and pressed to remove it. Once removed, the project is
	 * deleted from this computer.
	 *
	 * @param name Name typed.
	 * @return {@link #STARTED}, or why not.
	 */
	public synchronized String remove(String name) {
		if (this.state != State.LISTED) {
			return NOT_LISTED;
		}
		if ((this.application == null) || !this.application.equals(name)) {
			return WRONG_NAME;
		}
		String refused = this.refused(this.folder, this.project);
		if (refused != null) {
			return refused;
		}
		Path folder = this.folder;
		String project = this.project;
		this.state = State.REMOVING;
		this.executor.execute(() -> {
			Map<String, Object> answer = this.run(folder,
					Map.of("officebuild.confirm", name, "officebuild.deleteRepository", "true"));
			String status = status(answer);
			if ("removed".equals(status) || "nothing_found".equals(status)) {
				try {
					this.delete.delete(project);
				} catch (Exception ex) {
					System.err.println("Removed from AWS, but the project could not be deleted: " + ex.getMessage());
				}
			}
			synchronized (this) {
				if ("removed".equals(status) || "nothing_found".equals(status)) {
					this.state = State.REMOVED;
				} else {
					this.failed(answer);
				}
			}
		});
		return STARTED;
	}

	/**
	 * Asks the AI to explain what to do about what could not be removed.
	 *
	 * @return {@link #STARTED}, or why not.
	 */
	public synchronized String askForHelp() {
		if (this.state != State.FAILED) {
			return NOT_FAILED;
		}
		String project = this.project;
		String instruction = this.instruction();
		this.state = State.ADVISING;
		this.advice = null;
		this.executor.execute(() -> {
			Release.Turn turn;
			try {
				turn = this.ai.turn(project, instruction);
			} catch (RuntimeException ex) {
				turn = new Release.Turn(FAILED, null);
			}
			synchronized (this) {
				this.advice = ((turn.reason() == null) && (turn.said() != null) && !turn.said().isBlank())
						? turn.said().strip()
						: null;
				this.state = State.FAILED;
			}
		});
		return STARTED;
	}

	/**
	 * Closes what is shown, as the person pressed Close or Keep it.
	 *
	 * @return {@link #STARTED}, or {@link #BUSY} while a step runs.
	 */
	public synchronized String close() {
		if ((this.state == State.LISTING) || (this.state == State.REMOVING) || (this.state == State.ADVISING)) {
			return BUSY;
		}
		this.reset();
		return STARTED;
	}

	/**
	 * Obtains the instruction asking the AI for help. It holds the fixed status
	 * and what AWS says of each part left, never the person's details.
	 */
	String instruction() {
		StringBuilder text = new StringBuilder();
		text.append("The person pressed Remove from AWS in Office Assistant, to remove the application ")
				.append(this.application)
				.append(" from their AWS account for good, and start again. Some of it could not be removed, ")
				.append(this.failure).append(".");
		if (!this.left.isEmpty()) {
			text.append(" What is still there, with what AWS says:");
			for (Map<String, Object> part : this.left) {
				text.append("\n* ").append(part.get("kind")).append(" ").append(part.get("name"));
				if (part.get("region") != null) {
					text.append(" in ").append(part.get("region"));
				}
				if (part.get("reason") != null) {
					text.append(": ").append(part.get("reason"));
				}
			}
		}
		text.append("\nExplain to the person, in plain words and step by step, what to do in the AWS console to")
				.append(" remove what is left, or whether to press Remove from AWS again, such as when AWS was busy.")
				.append(" A CloudFront distribution on a flat-rate plan can only be removed once the plan ends, at the")
				.append(" end of the month. You can change nothing in AWS and nothing in the project.");
		return text.toString();
	}

	private String refused(Path folder, String project) {
		if ((this.state == State.LISTING) || (this.state == State.REMOVING) || (this.state == State.ADVISING)) {
			return BUSY;
		}
		if ((folder == null) || (project == null)) {
			return NO_PROJECT;
		}
		if (this.releasing.getAsBoolean()) {
			return RELEASING;
		}
		if (!this.connected.getAsBoolean()) {
			return NOT_CONNECTED;
		}
		return null;
	}

	private void reset() {
		this.state = State.IDLE;
		this.folder = null;
		this.project = null;
		this.application = null;
		this.found = List.of();
		this.left = List.of();
		this.failure = null;
		this.advice = null;
	}

	private void failed(Map<String, Object> answer) {
		String status = status(answer);
		this.failure = switch (String.valueOf(status)) {
		case "not_connected", "stack_not_removed", "partly_removed" -> status;
		default -> FAILED;
		};
		if (answer != null) {
			if (answer.get("found") != null) {
				this.found = parts(answer, "found");
			}
			this.left = parts(answer, "left");
		}
		this.state = State.FAILED;
	}

	private Map<String, Object> run(Path folder, Map<String, String> given) {
		Map<String, String> properties = new HashMap<>(given);
		String emulatorPort = System.getenv(GoingLive.EMULATOR_VARIABLE);
		if ((emulatorPort != null) && !emulatorPort.isBlank()) {
			properties.put("officebuild.emulatorPort", emulatorPort);
		}
		try {
			return this.destroy.destroy(folder, properties);
		} catch (Exception ex) {
			System.err.println("Removing from AWS failed: " + ex.getMessage());
			return null;
		}
	}

	private static String status(Map<String, Object> answer) {
		Object status = (answer == null) ? null : answer.get("status");
		return (status == null) ? null : String.valueOf(status);
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> parts(Map<String, Object> answer, String key) {
		Object parts = (answer == null) ? null : answer.get(key);
		List<Map<String, Object>> list = new ArrayList<>();
		if (parts instanceof List<?> given) {
			for (Object part : given) {
				if (part instanceof Map<?, ?> map) {
					list.add((Map<String, Object>) map);
				}
			}
		}
		return list;
	}

	/**
	 * What the page is shown of each part: never AWS's reasons, only for the AI.
	 */
	private static List<Map<String, String>> shown(List<Map<String, Object>> parts) {
		List<Map<String, String>> shown = new ArrayList<>();
		for (Map<String, Object> part : parts) {
			Map<String, String> entry = new LinkedHashMap<>();
			for (String key : List.of("kind", "name", "region")) {
				if (part.get(key) != null) {
					entry.put(key, String.valueOf(part.get(key)));
				}
			}
			shown.add(entry);
		}
		return shown;
	}

	/**
	 * Deletes the project from this computer, and the AWS profile taking its
	 * operations stack's narrow role, which is gone with it.
	 */
	private static void deleteProject(String project) throws Exception {
		AwsConnection.get().forgetNarrow();
		if (!Projects.get().delete(project)) {
			throw new IOException("Not deleted: " + project);
		}
	}

	/**
	 * Runs <code>destroy</code> with the person's full AWS session.
	 */
	private static Map<String, Object> destroyWithOfficeBuild(Path folder, Map<String, String> properties)
			throws Exception {
		try (PasswordPage passwords = new PasswordPage()) {
			OfficeBuildTools.Outcome outcome = new OfficeBuildTools(folder, Maven.installed(), passwords).destroy(null,
					properties, (line) -> System.out.println("Removing from AWS: " + line));
			return outcome.getDetails();
		}
	}

}
