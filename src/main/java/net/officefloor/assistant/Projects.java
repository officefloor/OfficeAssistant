package net.officefloor.assistant;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import net.officefloor.build.mcp.Maven;
import net.officefloor.build.mcp.Seeding;
import net.officefloor.build.mcp.Template;

/**
 * <p>
 * The person's projects: one folder in the work folder for each application,
 * and which one they are working on.
 * <p>
 * The first time, a project is seeded from OfficeBuild's template with a
 * default name, so the person starts at once. It is renamed once its
 * requirements are gathered. Further projects are started by the person, who
 * names them.
 * <p>
 * OfficeBuild's MCP server works in one project, so it is started again in the
 * project the person works on whenever that changes.
 *
 * @author Daniel Sagenschneider
 */
public class Projects {

	/**
	 * Name of the first project, until its requirements name it.
	 */
	public static final String DEFAULT_NAME = "my-application";

	/**
	 * Where the project worked on is kept, in the person's settings.
	 */
	static final String ACTIVE_FILE = ".officeassistant/active-project";

	/**
	 * Seeds a project.
	 */
	@FunctionalInterface
	public interface Seeder {

		/**
		 * Seeds a project.
		 *
		 * @param work Work folder.
		 * @param name Name of the project.
		 * @return {@link Seeding.Status}.
		 */
		Seeding.Status seed(Path work, String name);
	}

	/**
	 * Where the MCP server works.
	 */
	@FunctionalInterface
	public interface McpFolder {

		/**
		 * Starts the MCP server again, in the project's folder.
		 *
		 * @param folder Folder of the project.
		 */
		void workIn(Path folder);
	}

	/**
	 * Whether the projects are ready to work on.
	 */
	public enum State {

		/**
		 * A project is ready to work on.
		 */
		READY,

		/**
		 * A project is being seeded.
		 */
		SEEDING,

		/**
		 * Seeding the first project failed. The reason says why.
		 */
		FAILED
	}

	/**
	 * What the page is told of the projects.
	 *
	 * @param state    {@link State}, in lower case.
	 * @param reason   Why seeding failed, a {@link Seeding.Status} in lower case,
	 *                 or <code>null</code>.
	 * @param active   Project worked on, or <code>null</code> until one is ready.
	 * @param projects Every project, by name.
	 * @param named    Whether a project has been named, so the person is shown
	 *                 their projects. Until then there is only the first, with
	 *                 its default name.
	 */
	public record View(String state, String reason, String active, List<String> projects, boolean named) {
	}

	/**
	 * Singleton used by the web server.
	 */
	private static Projects singleton = null;

	/**
	 * Obtains the projects of the person.
	 *
	 * @return {@link Projects}.
	 */
	public static synchronized Projects get() {
		if (singleton == null) {
			Seeding seeding = new Seeding(Template.of(), Maven.installed());
			singleton = new Projects(StatusLogic.getWorkFolder(), Path.of(System.getProperty("user.home")),
					(work, name) -> seeding.seed(work, name, (line) -> System.out.println(line)), McpProcess.of());
		}
		return singleton;
	}

	/**
	 * Specifies the {@link Projects} the web server uses, for testing.
	 *
	 * @param projects {@link Projects}.
	 */
	static synchronized void use(Projects projects) {
		singleton = projects;
	}

	/**
	 * Work folder.
	 */
	private final Path work;

	/**
	 * Person's settings folder.
	 */
	private final Path home;

	/**
	 * {@link Seeder}.
	 */
	private final Seeder seeder;

	/**
	 * {@link McpFolder}.
	 */
	private final McpFolder mcp;

	/**
	 * Project being seeded, or <code>null</code>.
	 */
	private String seeding = null;

	/**
	 * Why seeding the first project failed, or <code>null</code>.
	 */
	private Seeding.Status failure = null;

	/**
	 * Project the MCP server works in, or <code>null</code>.
	 */
	private String mcpProject = null;

	/**
	 * Project the person chose to work on, or <code>null</code> until read from
	 * their settings.
	 */
	private String chosen = null;

	/**
	 * Instantiate.
	 *
	 * @param work   Work folder, holding a folder for each project.
	 * @param home   Person's settings folder.
	 * @param seeder {@link Seeder}.
	 * @param mcp    {@link McpFolder}.
	 */
	public Projects(Path work, Path home, Seeder seeder, McpFolder mcp) {
		this.work = work;
		this.home = home;
		this.seeder = seeder;
		this.mcp = mcp;
	}

	/**
	 * Lists the projects: each folder of the work folder holding an application.
	 *
	 * @return Names of the projects, sorted.
	 */
	public List<String> list() {
		if (!Files.isDirectory(this.work)) {
			return List.of();
		}
		try (Stream<Path> folders = Files.list(this.work)) {
			return folders.filter((folder) -> Seeding.isValidName(folder.getFileName().toString()))
					.filter((folder) -> Files.isRegularFile(folder.resolve("pom.xml")))
					.map((folder) -> folder.getFileName().toString()).sorted().toList();
		} catch (IOException ex) {
			return List.of();
		}
	}

	/**
	 * <p>
	 * Obtains the projects, for the page.
	 * <p>
	 * With no project yet, the first is seeded, with its default name. The MCP
	 * server is made to work in the active project.
	 *
	 * @return {@link View}.
	 */
	public synchronized View view() {
		List<String> projects = this.list();
		if (projects.isEmpty() && (this.seeding == null) && (this.failure == null)) {
			this.startSeeding(DEFAULT_NAME);
		}
		String active = this.active(projects);
		if ((active != null) && !active.equals(this.mcpProject)) {
			this.mcpProject = active;
			this.mcp.workIn(this.work.resolve(active));
		}
		State state = (this.seeding != null) ? State.SEEDING
				: (active != null) ? State.READY : (this.failure != null) ? State.FAILED : State.SEEDING;
		String reason = (state == State.FAILED) ? this.failure.name().toLowerCase(Locale.ROOT) : null;
		boolean named = projects.stream().anyMatch((project) -> !DEFAULT_NAME.equals(project));
		return new View(state.name().toLowerCase(Locale.ROOT), reason, (state == State.READY) ? active : null,
				projects, named);
	}

	/**
	 * Tries seeding the first project again, after it failed.
	 */
	public synchronized void retry() {
		this.failure = null;
	}

	/**
	 * Obtains the project worked on.
	 *
	 * @return Project worked on, or <code>null</code> while there is none ready.
	 */
	public synchronized String getActive() {
		if (this.seeding != null) {
			return null;
		}
		return this.active(this.list());
	}

	/**
	 * Starts a new project, which becomes the one worked on once seeded.
	 *
	 * @param name Name the person gave it.
	 * @return {@link Seeding.Status}: {@link Seeding.Status#SEEDED} once
	 *         seeding has started, or why it can not.
	 */
	public synchronized Seeding.Status start(String name) {
		if (!Seeding.isValidName(name)) {
			return Seeding.Status.NAME_NOT_VALID;
		}
		if ((this.seeding != null) || Files.exists(this.work.resolve(name))) {
			return Seeding.Status.ALREADY_EXISTS;
		}
		this.startSeeding(name);
		return Seeding.Status.SEEDED;
	}

	/**
	 * Works on another project.
	 *
	 * @param name Name of the project.
	 * @return <code>true</code> if it exists, and is now worked on.
	 */
	public synchronized boolean activate(String name) {
		if ((this.seeding != null) || !this.list().contains(name)) {
			return false;
		}
		this.setActive(name);
		return true;
	}

	/**
	 * Renames a project, such as the first once its requirements name it. The
	 * MCP server follows it, when it is the project worked on.
	 *
	 * @param from Current name.
	 * @param to   New name.
	 * @return {@link Seeding.Status}.
	 */
	public synchronized Seeding.Status rename(String from, String to) {
		if (this.seeding != null) {
			return Seeding.Status.ALREADY_EXISTS;
		}
		String active = this.active(this.list());
		Seeding.Status status = Seeding.rename(this.work, from, to);
		if ((status == Seeding.Status.RENAMED) && from.equals(active)) {
			this.setActive(to);
		}
		return status;
	}

	/**
	 * Seeds a project, in the background, as it can take minutes the first time.
	 */
	private void startSeeding(String name) {
		this.seeding = name;
		this.failure = null;
		Thread thread = new Thread(() -> {
			Seeding.Status status;
			try {
				status = this.seeder.seed(this.work, name);
			} catch (RuntimeException ex) {
				status = Seeding.Status.FAILED;
			}
			synchronized (this) {
				this.seeding = null;
				if (status == Seeding.Status.SEEDED) {
					this.setActive(name);
				} else if (this.list().isEmpty()) {
					this.failure = status;
				}
			}
		}, "Seeding " + name);
		thread.setDaemon(true);
		thread.start();
	}

	/**
	 * Obtains the project worked on: the one kept, or else the first.
	 */
	private String active(List<String> projects) {
		if (this.chosen == null) {
			Path file = this.home.resolve(ACTIVE_FILE);
			try {
				if (Files.isRegularFile(file)) {
					this.chosen = Files.readString(file, StandardCharsets.UTF_8).trim();
				}
			} catch (IOException ex) {
				// Use the first
			}
		}
		if ((this.chosen != null) && projects.contains(this.chosen)) {
			return this.chosen;
		}
		return projects.isEmpty() ? null : projects.get(0);
	}

	/**
	 * Keeps the project worked on, and has the MCP server work in it.
	 */
	private void setActive(String name) {
		this.chosen = name;
		Path file = this.home.resolve(ACTIVE_FILE);
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, name, StandardCharsets.UTF_8);
		} catch (IOException ex) {
			// Still worked on until OfficeAssistant restarts
		}
		if (!name.equals(this.mcpProject)) {
			this.mcpProject = name;
			this.mcp.workIn(this.work.resolve(name));
		}
	}

}
