package net.officefloor.assistant;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
 * <p>
 * Each project is a Git repository, and its {@link Change} under way gives its
 * state.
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

		/**
		 * Has the MCP server serve releasing, or prototyping, in the project's
		 * folder, starting it again only when that changes.
		 *
		 * @param folder      Folder of the project.
		 * @param isReleasing Whether releasing, else prototyping.
		 */
		default void serve(Path folder, boolean isReleasing) {
			// Nothing served, such as in tests
		}

		/**
		 * Stops working in the project, as it is deleted.
		 */
		default void leave() {
			// Nothing served, such as in tests
		}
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
	 * @param change   {@link Change.View} of the project worked on, or
	 *                 <code>null</code> when not known.
	 */
	public record View(String state, String reason, String active, List<String> projects, boolean named,
			Change.View change) {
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
			Change change = new Change(Questions.of(), Person.of(), () -> {
				AiStatus status = AiStatusLogic.getAiStatusFrom(AiClient.getAiUrl());
				return status.available ? status.provider : null;
			}, Clock.systemUTC()).pullWith((project) -> Release.get().pullMain(project))
					.pushWith((project) -> Release.get().pushPrototype(project));
			// The application runs in the MCP server, so is stopped before it
			// moves to another project, and started for the person to try after
			McpFolder mcp = McpProcess.of();
			McpFolder folder = new McpFolder() {

				@Override
				public void workIn(Path project) {
					Application.get().stop();
					mcp.workIn(project);
					Application.get().start(Projects.get().trying(), Projects.get().version());
				}

				@Override
				public void serve(Path project, boolean isReleasing) {
					// Started again by the release once it ends
					Application.get().stop();
					mcp.serve(project, isReleasing);
				}

				@Override
				public void leave() {
					Application.get().stop();
					mcp.leave();
				}
			};
			singleton = new Projects(StatusLogic.getWorkFolder(), Path.of(System.getProperty("user.home")),
					(work, name) -> seeding.seed(work, name, (line) -> System.out.println(line)), folder, change);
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
	 * {@link Change}, or <code>null</code> when changes are not followed, such as
	 * in tests of the projects alone.
	 */
	private final Change change;

	/**
	 * Longest between tries at making a project ready for its changes, when it
	 * failed, so the page asking each second does not wait each time.
	 */
	private static final long PREPARE_RETRY_MILLIS = 60_000;

	/**
	 * When each project last failed to be made ready for its changes.
	 */
	private final Map<String, Long> prepareFailed = new ConcurrentHashMap<>();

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
		this(work, home, seeder, mcp, null);
	}

	/**
	 * Instantiate.
	 *
	 * @param work   Work folder, holding a folder for each project.
	 * @param home   Person's settings folder.
	 * @param seeder {@link Seeder}.
	 * @param mcp    {@link McpFolder}.
	 * @param change {@link Change}, or <code>null</code> to not follow changes.
	 */
	public Projects(Path work, Path home, Seeder seeder, McpFolder mcp, Change change) {
		this.work = work;
		this.home = home;
		this.seeder = seeder;
		this.mcp = mcp;
		this.change = change;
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
	 * Whether a folder of the work folder is a Git repository, so is a project
	 * even while its files are being changed, such as its <code>pom.xml</code>
	 * missing for a moment. Then no project is seeded in its place.
	 */
	private boolean isAnyRepository() {
		if (!Files.isDirectory(this.work)) {
			return false;
		}
		try (Stream<Path> folders = Files.list(this.work)) {
			return folders.anyMatch((folder) -> Seeding.isValidName(folder.getFileName().toString())
					&& Files.isDirectory(folder.resolve(".git")));
		} catch (IOException ex) {
			return false;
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
		if (projects.isEmpty() && (this.seeding == null) && (this.failure == null) && !this.isAnyRepository()) {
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
		Change.View changeView = (state == State.READY) ? this.changeView(active) : null;
		return new View(state.name().toLowerCase(Locale.ROOT), reason, (state == State.READY) ? active : null,
				projects, named, changeView);
	}

	/**
	 * Obtains the change of a project, first making it ready for changes when it
	 * is not yet, such as a project from before changes were followed.
	 */
	private Change.View changeView(String project) {
		if (this.change == null) {
			return null;
		}
		Path folder = this.work.resolve(project);
		Change.View view = this.change.view(folder);
		Long failed = this.prepareFailed.get(project);
		if (needsPreparing(view)
				&& ((failed == null) || (System.currentTimeMillis() - failed > PREPARE_RETRY_MILLIS))) {
			this.prepare(project);
			view = this.change.view(folder);
		}
		return view;
	}

	/**
	 * Determines whether a project is not yet ready for its changes: not a
	 * repository, or never released with no change started.
	 */
	private static boolean needsPreparing(Change.View view) {
		return (view == null)
				|| ((view.id() == null) && Change.Stage.NEW.name().toLowerCase(Locale.ROOT).equals(view.stage()));
	}

	/**
	 * Makes a project ready for its changes. A project the person named is not
	 * asked its name.
	 */
	private void prepare(String project) {
		try {
			this.change.prepare(this.work.resolve(project), !DEFAULT_NAME.equals(project));
			if (needsPreparing(this.change.view(this.work.resolve(project)))) {
				// Such as when the questions could not be read
				this.prepareFailed.put(project, System.currentTimeMillis());
			} else {
				this.prepareFailed.remove(project);
			}
		} catch (Git.GitException ex) {
			System.err.println("The project " + project + " could not be made ready for its changes");
			this.prepareFailed.put(project, System.currentTimeMillis());
		}
	}

	/**
	 * Starts a change to the project worked on, after a release.
	 *
	 * @return {@link Change.Status}.
	 */
	public synchronized Change.Status startChange() {
		String active = this.getActive();
		if ((active == null) || (this.change == null)) {
			return Change.Status.FAILED;
		}
		return this.change.start(this.work.resolve(active), true);
	}

	/**
	 * <p>
	 * Takes the requirements of the change to the project worked on, once the AI
	 * has written them, after each of its turns.
	 * <p>
	 * A new project asked its name is renamed from the person's answer, unique
	 * among their projects.
	 *
	 * @return {@link Change.Requirements}, or <code>null</code> when there were
	 *         none to take.
	 */
	public synchronized Change.Requirements takeRequirements() {
		String active = this.getActive();
		if ((active == null) || (this.change == null)) {
			return null;
		}
		Change.Requirements requirements = this.change.takeRequirements(this.work.resolve(active));
		if ((requirements != null) && (requirements.name() != null)) {
			String name = this.uniqueName(projectName(requirements.name()), active);
			if ((name != null) && !name.equals(active)) {
				Seeding.Status renamed = this.rename(active, name);
				if (renamed != Seeding.Status.RENAMED) {
					System.err.println("The project could not be renamed: " + renamed.name().toLowerCase(Locale.ROOT));
				}
			}
		}
		return requirements;
	}

	/**
	 * Obtains the name of a project from the words the person gave: lower case
	 * letters, digits and hyphens, starting with a letter, up to 40 long. The
	 * page names a new project the same way.
	 *
	 * @param words Words the person gave.
	 * @return Name, or empty if the words give none.
	 */
	static String projectName(String words) {
		String name = words.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^[^a-z]+", "");
		if (name.length() > 40) {
			name = name.substring(0, 40);
		}
		return name.replaceAll("-+$", "");
	}

	/**
	 * Obtains a name not yet used by another project, adding a number when it
	 * is.
	 */
	private String uniqueName(String name, String current) {
		if (!Seeding.isValidName(name)) {
			return null;
		}
		String unique = name;
		for (int number = 2; Files.exists(this.work.resolve(unique)) && !unique.equals(current); number++) {
			String suffix = "-" + number;
			unique = name.substring(0, Math.min(name.length(), 40 - suffix.length())) + suffix;
		}
		return unique;
	}

	/**
	 * Keeps a prompt of the change to the project worked on, once the AI's turn
	 * is done, committing it with what the AI changed for it.
	 *
	 * @param prompt {@link Change.Prompt}.
	 * @return Number of the prompt, or <code>null</code> when not prototyping.
	 */
	public synchronized String keepPrompt(Change.Prompt prompt) {
		String active = this.getActive();
		if ((active == null) || (this.change == null)) {
			return null;
		}
		return this.change.keepPrompt(this.work.resolve(active), prompt);
	}

	/**
	 * Obtains what the person tries in the project worked on.
	 *
	 * @return {@link Change.Trying}, or <code>null</code> when there is nothing
	 *         to try.
	 */
	public synchronized Change.Trying trying() {
		String active = this.getActive();
		if ((active == null) || (this.change == null)) {
			return null;
		}
		return this.change.trying(this.work.resolve(active));
	}

	/**
	 * Obtains the version of the application of the project worked on, as
	 * committed.
	 *
	 * @return Version, or <code>null</code> when not known.
	 */
	public synchronized String version() {
		String active = this.getActive();
		return (active == null) ? null : Change.version(this.work.resolve(active));
	}

	/**
	 * Obtains the folder of the project worked on.
	 *
	 * @return Folder, or <code>null</code> while there is none ready.
	 */
	public synchronized Path activeFolder() {
		String active = this.getActive();
		return (active == null) ? null : this.work.resolve(active);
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
	 * <p>
	 * Deletes a project from this computer, once removed from AWS, so the person
	 * starts again.
	 * <p>
	 * The MCP server and the application stop working in it first. The project
	 * worked on is then the first left, or with none left, the first is seeded
	 * again with its default name.
	 *
	 * @param name Name of the project.
	 * @return <code>true</code> if deleted.
	 */
	public synchronized boolean delete(String name) {
		if ((this.seeding != null) || !this.list().contains(name)) {
			return false;
		}
		if (name.equals(this.mcpProject)) {
			this.mcpProject = null;
			this.mcp.leave();
		}
		if (name.equals(this.active(this.list()))) {
			this.chosen = null;
			try {
				Files.deleteIfExists(this.home.resolve(ACTIVE_FILE));
			} catch (IOException ex) {
				// The first left is worked on, as the one kept is gone
			}
		}
		this.prepareFailed.remove(name);
		Path folder = this.work.resolve(name);
		try (Stream<Path> paths = Files.walk(folder)) {
			for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(path);
			}
		} catch (IOException | UncheckedIOException ex) {
			System.err.println("The project " + name + " could not be deleted: " + ex.getMessage());
			return false;
		}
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
		if (status == Seeding.Status.RENAMED) {
			if ((this.change != null) && !this.change.renamed(this.work.resolve(to), deployingPom(this.work.resolve(to)))) {
				System.err.println("Renaming the application could not be committed");
			}
			if (from.equals(active)) {
				this.setActive(to);
			}
		}
		return status;
	}

	/**
	 * Obtains the folder where OfficeBuild's <code>run</code> describes the
	 * application of the project worked on, once running.
	 *
	 * @return Folder, or <code>null</code> when not known.
	 */
	public Path runFolder() {
		Path folder = this.activeFolder();
		String pom = (folder == null) ? null : deployingPom(folder);
		if (pom == null) {
			return null;
		}
		Path module = folder.resolve(pom).getParent();
		return module.resolve("target").resolve("officebuild").resolve("run");
	}

	/**
	 * Obtains the <code>pom.xml</code> naming the application, relative to the
	 * project.
	 *
	 * @return Path, or <code>null</code> if not found.
	 */
	private static String deployingPom(Path folder) {
		try {
			String module = net.officefloor.build.mcp.Project.find(folder).getModule();
			return ".".equals(module) ? "pom.xml" : module.replace('\\', '/') + "/pom.xml";
		} catch (IOException | RuntimeException ex) {
			return null;
		}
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
			if ((status == Seeding.Status.SEEDED) && (this.change != null)) {
				// Ready for its first change before it is shown. Not holding the
				// lock, as reading the questions may take a while, and the page
				// is not shown the project until seeding ends.
				this.prepare(name);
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

	/**
	 * Has the MCP server serve releasing, or prototyping, in the project it
	 * works in. A project it does not work in is left, as it serves as Git
	 * shows once it moves there.
	 *
	 * @param folder      Folder of the project.
	 * @param isReleasing Whether releasing, else prototyping.
	 */
	public synchronized void serve(Path folder, boolean isReleasing) {
		if ((this.mcpProject != null) && this.work.resolve(this.mcpProject).equals(folder)) {
			this.mcp.serve(folder, isReleasing);
		}
	}

}
