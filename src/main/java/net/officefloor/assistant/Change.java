package net.officefloor.assistant;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * <p>
 * The change being made to a project, known from its Git status, never from
 * the AI's words.
 * <p>
 * Each change is on a branch of its own, started from {@link Git#MAIN}, with a
 * folder of its own in <code>changes</code>. It starts with questions, which the
 * AI works through with the person, guided by the section OfficeAssistant writes
 * into the project's <code>AGENTS.md</code>. Once the AI writes the change's
 * <code>requirements.json</code>, building starts. A change's folder is only made
 * on its branch, so one on {@link Git#MAIN} means a change was released.
 * <p>
 * While prototyping, each prompt is kept in the change's folder, numbered in
 * order from <code>0001</code>, and committed with what the AI changed for it.
 *
 * @author Daniel Sagenschneider
 */
public class Change {

	/**
	 * The state of the project.
	 */
	public enum Stage {

		/**
		 * The first change of a new project, with its questions not yet answered.
		 */
		NEW,

		/**
		 * A change after a release, with its questions not yet answered.
		 */
		GATHERING,

		/**
		 * A change with its questions answered, being built.
		 */
		PROTOTYPING,

		/**
		 * The change is being released, by the {@link Release} run, or is ready
		 * to go live.
		 */
		RELEASING,

		/**
		 * The last change is released, with nothing under way.
		 */
		RELEASED
	}

	/**
	 * Why a change could not be started, or that it was.
	 */
	public enum Status {

		/**
		 * The change was started.
		 */
		STARTED,

		/**
		 * A change is already under way.
		 */
		ALREADY_STARTED,

		/**
		 * The questions could not be read, nor a copy kept from before.
		 */
		QUESTIONS_UNAVAILABLE,

		/**
		 * Git could not start it.
		 */
		FAILED
	}

	/**
	 * What the page is told of the change.
	 *
	 * @param stage {@link Stage}, in lower case.
	 * @param id       Identifier of the change under way, or <code>null</code>
	 *                 when none is.
	 * @param building Whether its requirements are taken with nothing yet
	 *                 built from them, so OfficeAssistant starts the first
	 *                 build.
	 * @param joining  Whether {@link Git#MAIN} moved on in a way that could not
	 *                 be joined with the change by itself, so OfficeAssistant has
	 *                 the AI join them, with {@link #joiningPrompt(Path)}.
	 */
	public record View(String stage, String id, boolean building, boolean joining) {

		/**
		 * Instantiate, while nothing waits to be joined.
		 *
		 * @param stage    {@link Stage}, in lower case.
		 * @param id       Identifier of the change under way, or
		 *                 <code>null</code>.
		 * @param building Whether nothing is yet built from its requirements.
		 */
		public View(String stage, String id, boolean building) {
			this(stage, id, building, false);
		}

		/**
		 * Instantiate, while nothing waits to be built.
		 *
		 * @param stage {@link Stage}, in lower case.
		 * @param id    Identifier of the change under way, or <code>null</code>.
		 */
		public View(String stage, String id) {
			this(stage, id, false, false);
		}
	}

	/**
	 * The requirements, once taken.
	 *
	 * @param id   Identifier of the change.
	 * @param name The person's answer naming a new project, to rename it from, or
	 *             <code>null</code> when not asked.
	 */
	public record Requirements(String id, String name) {
	}

	/**
	 * What the person tries in the application, and where what they do in it is
	 * kept.
	 *
	 * @param change      Change whose usage is put back.
	 * @param prompt      Prompt being tried, as
	 *                    <code>&lt;change&gt;/&lt;prompt&gt;</code>.
	 * @param startedFrom Prompt the change started from, whose usage is also put
	 *                    back, or <code>null</code>.
	 */
	public record Trying(String change, String prompt, String startedFrom) {
	}

	/**
	 * A prompt the person gave while prototyping, once the AI's turn is done.
	 *
	 * @param given    When the person gave it.
	 * @param text     The prompt, as text.
	 * @param response The AI's response.
	 */
	public record Prompt(Instant given, String text, String response) {
	}

	/**
	 * Prompt tried before a change's first prompt, standing for the template.
	 */
	static final String FIRST_PROMPT = "0000";

	/**
	 * Version of the format of a prompt's file.
	 */
	public static final int PROMPT_VERSION = 1;

	/**
	 * A prompt's file, by its number.
	 */
	private static final Pattern PROMPT_FILE = Pattern.compile("(\\d{4})\\.json");

	/**
	 * Folder of the changes in a project.
	 */
	public static final String CHANGES = "changes";

	/**
	 * Start of the branch of each change.
	 */
	public static final String BRANCH = "change/";

	/**
	 * Branch releasing a change, holding only the clean change. There is one, as
	 * only one change is released at a time, and the release pipeline deploys
	 * it. Its first commit names the change in {@link #RELEASE_CHANGE}.
	 */
	public static final String RELEASE_BRANCH = "release";

	/**
	 * Trailer of the release branch's first commit naming the change it
	 * releases.
	 */
	public static final String RELEASE_CHANGE = "Release-Change";

	/**
	 * File of a change's questions.
	 */
	public static final String QUESTIONS_FILE = "questions.json";

	/**
	 * File of a change's requirements, written by the AI.
	 */
	public static final String REQUIREMENTS_FILE = "requirements.json";

	/**
	 * Format of the requirements.
	 */
	public static final int REQUIREMENTS_VERSION = 1;

	/**
	 * What OfficeAssistant says for the person to open a conversation while the
	 * questions are worked through, so the AI asks the first question without
	 * the person having to say anything.
	 */
	public static final String OPENING = "Ask me your first question.";

	/**
	 * Opens the conversation once the requirements are taken, so the AI builds
	 * them without the person having to say anything. It is kept as the
	 * change's first prompt, as it changes the application.
	 */
	public static final String BUILDING = "Build what the requirements ask for.";

	/**
	 * File guiding the AI, holding the section OfficeAssistant writes.
	 */
	public static final String AGENTS_FILE = "AGENTS.md";

	/**
	 * Start of the section OfficeAssistant writes into {@link #AGENTS_FILE}.
	 */
	static final String SECTION_START = "<!-- officeassistant:change -->";

	/**
	 * End of the section OfficeAssistant writes into {@link #AGENTS_FILE}.
	 */
	static final String SECTION_END = "<!-- /officeassistant:change -->";

	/**
	 * Format of a change's identifier: when it started.
	 */
	private static final DateTimeFormatter ID_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH-mm-ss'Z'",
			Locale.ROOT);

	/**
	 * Pattern of a change's identifier.
	 */
	private static final Pattern ID = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}-\\d{2}-\\d{2}Z");

	/**
	 * Largest requirements file read.
	 */
	private static final long MAX_REQUIREMENTS = 256 * 1024;

	/**
	 * JSON mapper.
	 */
	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * {@link Questions}, or <code>null</code> when none were given.
	 */
	private final Questions questions;

	/**
	 * {@link Person} asking for the changes.
	 */
	private final Person person;

	/**
	 * Obtains the AI's provider, such as <code>claude</code>, or
	 * <code>null</code> when not known.
	 */
	private final Supplier<String> provider;

	/**
	 * {@link Clock}, for when each change starts.
	 */
	private final Clock clock;

	/**
	 * Takes in {@link Git#MAIN} as kept in the person's AWS account, before a
	 * change of a released project starts from it.
	 */
	private volatile java.util.function.Consumer<Path> pull = (folder) -> {
		// Nothing kept elsewhere
	};

	/**
	 * Takes in {@link Git#MAIN} as kept elsewhere before each change of a
	 * released project starts, as an upgrade, or the person on another
	 * computer, may have moved it on.
	 *
	 * @param pull Takes it in, leaving {@link Git#MAIN} as it is if it can not.
	 * @return <code>this</code>.
	 */
	public Change pullWith(java.util.function.Consumer<Path> pull) {
		this.pull = pull;
		return this;
	}

	private volatile java.util.function.Consumer<Path> push = (folder) -> {
		// Nothing kept elsewhere
	};

	/**
	 * Keeps the prototype's branch elsewhere after each prompt is kept, so it
	 * is not only on this computer.
	 *
	 * @param push Keeps it, never stopping the prompt being kept.
	 * @return <code>this</code>.
	 */
	public Change pushWith(java.util.function.Consumer<Path> push) {
		this.push = push;
		return this;
	}

	/**
	 * Instantiate.
	 *
	 * @param questions {@link Questions}, or <code>null</code> when none were
	 *                  given.
	 * @param person    {@link Person} asking for the changes.
	 * @param provider  Obtains the AI's provider, such as <code>claude</code>.
	 * @param clock     {@link Clock}.
	 */
	public Change(Questions questions, Person person, Supplier<String> provider, Clock clock) {
		this.questions = questions;
		this.person = person;
		this.provider = provider;
		this.clock = clock;
	}

	/**
	 * Makes a project ready for its changes: a Git repository with what is there
	 * committed on {@link Git#MAIN}, then its first change started when it has
	 * never been released.
	 *
	 * @param folder Folder of the project.
	 * @param named  Whether the person named the project when starting it, so
	 *               its name is not asked.
	 * @throws Git.GitException If Git fails.
	 */
	public void prepare(Path folder, boolean named) throws Git.GitException {
		Git git = new Git(folder);
		if (!git.isRepository()) {
			git.init();
			git.commitAll("Set up " + folder.getFileName() + " from the template", this.author(Person.OFFICEASSISTANT));
		}
		if (Git.MAIN.equals(git.branch()) && (goingLive(git) == null) && !released(git)) {
			this.start(folder, named);
		}
	}

	/**
	 * Obtains the state of the project.
	 *
	 * @param folder Folder of the project.
	 * @return {@link View}, or <code>null</code> if it is not yet a repository.
	 */
	public View view(Path folder) {
		Git git = new Git(folder);
		if (!git.isRepository()) {
			return null;
		}
		try {
			String branch = git.branch();
			Release.Reached reached = Release.reached(git);
			if (reached != null) {
				return new View(Stage.RELEASING.name().toLowerCase(Locale.ROOT), reached.id());
			}
			String id = changeId(branch);
			Stage stage;
			if (id == null) {
				// Found before whether released, as the release branch goes only once merged
				String goingLive = goingLive(git);
				if (released(git)) {
					stage = Stage.RELEASED;
				} else if (goingLive != null) {
					stage = Stage.RELEASING;
					id = goingLive;
				} else {
					stage = Stage.NEW;
				}
			} else if (git.has("HEAD", CHANGES + "/" + id + "/" + REQUIREMENTS_FILE)) {
				// Taken, as committed once every question is worked through
				stage = Stage.PROTOTYPING;
			} else {
				stage = released(git) ? Stage.GATHERING : Stage.NEW;
			}
			boolean building = (stage == Stage.PROTOTYPING) && FIRST_PROMPT.equals(lastPrompt(folder, id));
			boolean joining = (stage == Stage.PROTOTYPING) && git.isMerging();
			return new View(stage.name().toLowerCase(Locale.ROOT), id, building, joining);
		} catch (Git.GitException | IOException ex) {
			return null;
		}
	}

	/**
	 * Obtains what the person tries: the last prompt of the change being
	 * prototyped, or the last prompt released, so what they do before the next
	 * change's first prompt belongs to the release.
	 *
	 * @param folder Folder of the project.
	 * @return {@link Trying}, or <code>null</code> when there is nothing to try
	 *         yet, as for a new project still being asked its questions.
	 */
	public Trying trying(Path folder) {
		Git git = new Git(folder);
		if (!git.isRepository()) {
			return null;
		}
		try {
			String last = null;
			if (git.has(Git.MAIN, CHANGES)) {
				last = git.folders(Git.MAIN, CHANGES).stream().filter((name) -> ID.matcher(name).matches())
						.max(String::compareTo).orElse(null);
			}
			String released = (last == null) ? null : last + "/" + lastPrompt(folder, last);
			String branch = git.branch();
			String id = changeId(branch);
			if (id == null) {
				// Released cleanly, the change is still the one tried
				id = releaseId(git);
			}
			if ((id != null) && git.has("HEAD", CHANGES + "/" + id + "/" + REQUIREMENTS_FILE)) {
				String prompt = lastPrompt(folder, id);
				if (!FIRST_PROMPT.equals(prompt)) {
					return new Trying(id, id + "/" + prompt, released);
				}
				// Until its first prompt, what is tried is still what was released
				return new Trying(id, (released != null) ? released : id + "/" + FIRST_PROMPT, released);
			}
			return (last == null) ? null : new Trying(last, released, null);
		} catch (Git.GitException | IOException ex) {
			return null;
		}
	}

	/**
	 * Obtains the version of the application, as committed: its files, without
	 * the history of its changes, which never changes what runs.
	 *
	 * @param folder Folder of the project.
	 * @return Version, or <code>null</code> when not known.
	 */
	public static String version(Path folder) {
		Git git = new Git(folder);
		return git.isRepository() ? git.tree(CHANGES) : null;
	}

	/**
	 * Keeps a prompt of the change being prototyped, once the AI's turn is done:
	 * writes it, numbered after the last, with who gave it, then commits it with
	 * what the AI changed for it, and the usage of what was tried before it.
	 *
	 * @param folder Folder of the project.
	 * @param prompt {@link Prompt}.
	 * @return Number of the prompt, such as <code>0001</code>, or
	 *         <code>null</code> when not prototyping, as when the prompt answered
	 *         the change's questions.
	 */
	public String keepPrompt(Path folder, Prompt prompt) {
		Git git = new Git(folder);
		try {
			if (!git.isRepository()) {
				return null;
			}
			Release.Reached reached = Release.reached(git);
			boolean reviewing = (reached != null) && (reached.stage() == Release.Stage.REVIEW)
					&& (Release.paused(folder) == null);
			// A fix in final review is kept as a prompt, on the release branch
			String id = reviewing ? reached.id() : changeId(git.branch());
			if ((id == null) || !git.has("HEAD", CHANGES + "/" + id + "/" + REQUIREMENTS_FILE)
					|| ((reached != null) && !reviewing)) {
				// Not prototyping, as the questions are being answered, or the
				// change is being released
				return null;
			}
			boolean joining = !reviewing && git.isMerging();
			if (joining && isStillConflicted(git)) {
				// Kept once every conflict is joined, so the merge stays open until then
				return null;
			}
			String number = String.format(Locale.ROOT, "%04d",
					Integer.parseInt(lastPrompt(folder, id)) + 1);

			ObjectNode kept = mapper.createObjectNode();
			kept.put("version", PROMPT_VERSION);
			kept.put("given", prompt.given().toString());
			ObjectNode by = kept.putObject("by");
			by.put("name", this.person.name());
			by.put("login", this.person.login());
			kept.put("prompt", prompt.text());
			kept.put("response", prompt.response());
			Files.writeString(folder.resolve(CHANGES).resolve(id).resolve(number + ".json"),
					mapper.writerWithDefaultPrettyPrinter().writeValueAsString(kept) + "\n", StandardCharsets.UTF_8);
			// Joining, the commit ends the merge of main, with what the AI joined
			git.commitAll("Prompt " + number + " of the change " + id + (joining ? ", joining main" : ""),
					this.author(this.provider.get()));
			if (!reviewing) {
				this.push.accept(folder);
			}
			return number;
		} catch (Git.GitException | IOException | RuntimeException ex) {
			return null;
		}
	}

	/**
	 * Indicates whether a file the merge of {@link Git#MAIN} left in conflict
	 * still holds a mark Git left.
	 */
	private static boolean isStillConflicted(Git git) throws Git.GitException, IOException {
		for (String path : git.conflicted()) {
			Path file = git.folder().resolve(path);
			if (Files.isRegularFile(file)) {
				for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
					if (line.startsWith("<<<<<<< ") || line.startsWith(">>>>>>> ") || line.equals("=======")) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/**
	 * Obtains the fixed prompt having the AI join {@link Git#MAIN}, which moved
	 * on while the change was made, with the change, then tell the person what
	 * changed on it, so they try it with their change before releasing again.
	 *
	 * @param folder Folder of the project, with the merge open.
	 * @return Prompt, or <code>null</code> when nothing is to be joined.
	 */
	public static String joiningPrompt(Path folder) {
		Git git = new Git(folder);
		try {
			if (!git.isMerging()) {
				return null;
			}
			List<String> conflicted = git.conflicted();
			List<String> live = new ArrayList<>();
			if (git.has("MERGE_HEAD", CHANGES)) {
				List<String> here = git.has("HEAD", CHANGES) ? git.folders("HEAD", CHANGES) : List.of();
				for (String change : git.folders("MERGE_HEAD", CHANGES)) {
					if (ID.matcher(change).matches() && !here.contains(change)) {
						live.add(CHANGES + "/" + change + "/" + Release.RELEASE_FILE);
					}
				}
			}
			StringBuilder prompt = new StringBuilder();
			prompt.append("The application's main moved on while this change was made, as other changes went live,")
					.append(" in a way that could not be joined with this change by itself. Join them now.\n\n")
					.append("Git marked where in each of these files:");
			for (String path : conflicted) {
				prompt.append("\n- ").append(path);
			}
			prompt.append("\n\nIn each, keep both what main now has and what this change does, then remove every")
					.append(" mark Git left: the lines starting <<<<<<<, ======= and >>>>>>>. Then build the")
					.append(" application, so it runs with both.\n\n");
			if (!live.isEmpty()) {
				prompt.append("What went live on main is described in:");
				for (String path : live) {
					prompt.append("\n- ").append(path);
				}
				prompt.append("\n\n");
			}
			prompt.append("Then tell the person, in plain words, what changed on main, and what to try in the")
					.append(" application, so they see their change works with it before pressing Release again.");
			return prompt.toString();
		} catch (Git.GitException ex) {
			return null;
		}
	}

	/**
	 * <p>
	 * Commits renaming the project, which renames the application in the
	 * module deploying it, so the change's next commit holds only its own.
	 * <p>
	 * The name is the project's, not part of the change, so it is committed on
	 * {@link Git#MAIN} too, then {@link Git#MAIN} is merged into the change. The
	 * change then leaves {@link Git#MAIN} after the rename, so its release keeps
	 * the name without making it again.
	 *
	 * @param folder Folder of the project, once renamed.
	 * @param pom    The <code>pom.xml</code> naming the application, relative to
	 *               the project, or <code>null</code> if not known, so it is
	 *               committed only on the change.
	 * @return <code>true</code> when committed, or nothing was changed.
	 */
	public boolean renamed(Path folder, String pom) {
		Git git = new Git(folder);
		try {
			if (!git.isRepository()) {
				return true;
			}
			String message = "Rename the application to " + folder.getFileName();
			Git.Author author = this.author(Person.OFFICEASSISTANT);
			git.commitAll(message, author);
			String branch = git.branch();
			if ((pom != null) && (branch != null) && !Git.MAIN.equals(branch)) {
				git.commitOnto(Git.MAIN, pom, message, author);
				git.merge(Git.MAIN, "Take the application's name from " + Git.MAIN, author);
			}
			return true;
		} catch (Git.GitException ex) {
			return false;
		}
	}

	/**
	 * Obtains the number of a change's last prompt.
	 *
	 * @param folder Folder of the project.
	 * @param id     Identifier of the change.
	 * @return Number, or {@link #FIRST_PROMPT} when it has none.
	 */
	private static String lastPrompt(Path folder, String id) throws IOException {
		Path changeFolder = folder.resolve(CHANGES).resolve(id);
		if (!Files.isDirectory(changeFolder)) {
			return FIRST_PROMPT;
		}
		try (var files = Files.list(changeFolder)) {
			return files.map((file) -> PROMPT_FILE.matcher(file.getFileName().toString()))
					.filter(java.util.regex.Matcher::matches).map((matcher) -> matcher.group(1))
					.max(String::compareTo).orElse(FIRST_PROMPT);
		}
	}

	/**
	 * Starts a change: its branch from {@link Git#MAIN}, its questions, and the
	 * guidance for working through them in <code>AGENTS.md</code>.
	 *
	 * @param folder Folder of the project.
	 * @param named  Whether the person named the project when starting it, so
	 *               its name is not asked.
	 * @return {@link Status}.
	 */
	public Status start(Path folder, boolean named) {
		Git git = new Git(folder);
		try {
			if (!Git.MAIN.equals(git.branch())) {
				return Status.ALREADY_STARTED;
			}
			boolean released = released(git);
			if (released && git.isClean()) {
				// From main as kept, so the change starts from what is live
				this.pull.accept(folder);
			}
			Questions.Set set = (this.questions == null) ? null
					: this.questions.get(released ? Questions.CHANGE : Questions.PROJECT);
			if (set == null) {
				return Status.QUESTIONS_UNAVAILABLE;
			}
			if (released || named) {
				// Only a new project the person has not named is asked its name
				set = set.without(Questions.NAME);
			}

			String id = ID_FORMAT.format(this.clock.instant().atOffset(ZoneOffset.UTC));
			git.startBranch(BRANCH + id, Git.MAIN);
			Path changeFolder = folder.resolve(CHANGES).resolve(id);
			Files.createDirectories(changeFolder);
			Files.writeString(changeFolder.resolve(QUESTIONS_FILE), questionsJson(set), StandardCharsets.UTF_8);
			writeSection(folder, askingSection(id, set));
			git.commitAll("Start the change " + id + ", with its questions", this.author(Person.OFFICEASSISTANT));
			return Status.STARTED;
		} catch (Git.GitException | IOException ex) {
			return Status.FAILED;
		}
	}

	/**
	 * Takes the change's requirements, once the AI has written them: checks every
	 * question is worked through, adds who gave the answers, and commits them, so
	 * building starts.
	 *
	 * @param folder Folder of the project.
	 * @return {@link Requirements}, or <code>null</code> while there are none to
	 *         take, or they are not yet complete.
	 */
	public Requirements takeRequirements(Path folder) {
		Git git = new Git(folder);
		try {
			if (!git.isRepository()) {
				return null;
			}
			String id = changeId(git.branch());
			if (id == null) {
				return null;
			}
			String path = CHANGES + "/" + id + "/" + REQUIREMENTS_FILE;
			Path file = folder.resolve(path);
			if (!Files.isRegularFile(file) || (Files.size(file) > MAX_REQUIREMENTS) || git.has("HEAD", path)) {
				// None yet, or already taken
				return null;
			}
			JsonNode asked = mapper.readTree(Files.readString(folder.resolve(CHANGES).resolve(id).resolve(QUESTIONS_FILE),
					StandardCharsets.UTF_8));
			JsonNode written = mapper.readTree(Files.readString(file, StandardCharsets.UTF_8));
			String name = complete(asked, written);
			if (name == null) {
				return null;
			}

			// Who gave the answers, as the AI does not know
			ObjectNode requirements = (ObjectNode) written;
			ObjectNode by = requirements.putObject("by");
			by.put("name", this.person.name());
			by.put("login", this.person.login());
			Files.writeString(file, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(requirements) + "\n",
					StandardCharsets.UTF_8);
			writeSection(folder, buildingSection(id));
			git.commitAll("Write the requirements of the change " + id, this.author(this.provider.get()));
			return new Requirements(id, name.isEmpty() ? null : name);
		} catch (Git.GitException | IOException | RuntimeException ex) {
			return null;
		}
	}

	/**
	 * Checks the requirements work through every question.
	 *
	 * @param asked   The change's questions.
	 * @param written The requirements the AI wrote.
	 * @return The answer naming the project, empty when not asked, or
	 *         <code>null</code> if not complete.
	 */
	static String complete(JsonNode asked, JsonNode written) {
		if (!written.isObject() || (written.path("version").asInt(-1) != REQUIREMENTS_VERSION)) {
			return null;
		}
		String set = asked.path("set").asString("");
		if (!set.equals(written.path("set").asString("")) || written.path("summary").asString("").isBlank()) {
			return null;
		}
		Map<String, JsonNode> answers = new HashMap<>();
		for (JsonNode answer : written.path("answers")) {
			answers.put(answer.path("id").asString(""), answer);
		}
		String name = "";
		for (JsonNode question : asked.path("questions")) {
			String id = question.path("id").asString("");
			JsonNode answer = answers.get(id);
			if (answer == null) {
				return null;
			}
			String text = answer.path("answer").asString("");
			boolean skipped = answer.path("skipped").asBoolean(false);
			if (text.isBlank() && !(skipped && Questions.CHANGE.equals(set))) {
				// Only a change's questions may be skipped
				return null;
			}
			if (Questions.NAME.equals(id)) {
				name = text.strip();
			}
		}
		return name;
	}

	/**
	 * Obtains the author of a commit made for the person.
	 *
	 * @param maker Who makes the change: the AI's provider, or
	 *              {@link Person#OFFICEASSISTANT}.
	 * @return {@link Git.Author}.
	 */
	private Git.Author author(String maker) {
		return new Git.Author(this.person.name(), this.person.email(maker));
	}

	/**
	 * Obtains the identifier of the change on a branch.
	 *
	 * @param branch Branch, or <code>null</code>.
	 * @return Identifier, or <code>null</code> if not a change's branch.
	 */
	static String changeId(String branch) {
		if ((branch == null) || !branch.startsWith(BRANCH)) {
			return null;
		}
		String id = branch.substring(BRANCH.length());
		return ID.matcher(id).matches() ? id : null;
	}

	/**
	 * Obtains the identifier of the change the release branch releases, while
	 * on it, from the trailer of its first commit.
	 *
	 * @param git {@link Git} of the project.
	 * @return Identifier, or <code>null</code> if not on the release branch.
	 * @throws Git.GitException If Git fails.
	 */
	static String releaseId(Git git) throws Git.GitException {
		if (!RELEASE_BRANCH.equals(git.branch())) {
			return null;
		}
		return releaseId(git, "HEAD");
	}

	/**
	 * Obtains the change on the release branch, while there is one. Going live
	 * switches to {@link Git#MAIN} a moment before the release branch is merged
	 * into it, so a first release is not yet seen as released, and must not be
	 * taken for a new project.
	 */
	private static String goingLive(Git git) throws Git.GitException {
		return git.hasBranch(RELEASE_BRANCH) ? releaseId(git, RELEASE_BRANCH) : null;
	}

	/**
	 * Obtains the change a revision of the release branch releases.
	 */
	private static String releaseId(Git git, String revision) throws Git.GitException {
		// The newest naming a change, as the first commits of earlier releases are older
		List<String> named = git.trailers(RELEASE_CHANGE, revision);
		String id = named.isEmpty() ? null : named.get(0);
		return ((id != null) && ID.matcher(id).matches()) ? id : null;
	}

	/**
	 * Determines whether a change was released: its folder is on
	 * {@link Git#MAIN}.
	 */
	private static boolean released(Git git) throws Git.GitException {
		if (!git.has(Git.MAIN, CHANGES)) {
			return false;
		}
		return git.folders(Git.MAIN, CHANGES).stream().anyMatch((folder) -> ID.matcher(folder).matches());
	}

	/**
	 * The change's questions, as the AI reads them.
	 */
	private static String questionsJson(Questions.Set set) {
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("version", Questions.VERSION);
		json.put("set", set.id());
		json.put("title", set.title());
		List<Map<String, String>> questions = new ArrayList<>();
		for (Questions.Question question : set.questions()) {
			questions.add(Map.of("id", question.id(), "text", question.text()));
		}
		json.put("questions", questions);
		return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(json) + "\n";
	}

	/**
	 * The section guiding the AI while the questions are worked through.
	 */
	static String askingSection(String id, Questions.Set set) {
		StringBuilder section = new StringBuilder();
		section.append("## This change\n\n");
		section.append("This change is `").append(id).append("`, ").append(lowerFirst(set.title()))
				.append(". Nothing is built until its questions are worked through with the person.\n\n");
		section.append("When the person has said nothing yet, Office Assistant opens the conversation for them with `")
				.append(OPENING).append("` So start with the first question that is needed.\n\n");
		section.append("The questions are in `").append(CHANGES).append('/').append(id).append('/')
				.append(QUESTIONS_FILE).append("`. Work through them like this:\n\n");
		for (String line : set.guidance()) {
			section.append("* ").append(line).append('\n');
		}
		section.append("\nThen write `").append(CHANGES).append('/').append(id).append('/').append(REQUIREMENTS_FILE)
				.append("`, and stop. Office Assistant then starts the building, in a new conversation, with `")
				.append(BUILDING).append("`\n");
		section.append("It holds `version` ").append(REQUIREMENTS_VERSION).append(", `set` `").append(set.id())
				.append("`, your short `summary` of what is to be built, and `answers`: for each question its `id`, ")
				.append("the `question` as you asked it, and the person's `answer`, in their own words.\n");
		if (Questions.CHANGE.equals(set.id())) {
			section.append("A question you skipped, as the request or the application already answer it, has ")
					.append("`skipped` set to `true` in place of an answer.\n");
		} else {
			section.append("Every question needs an answer.\n");
		}
		section.append("\n```json\n{\n  \"version\": ").append(REQUIREMENTS_VERSION).append(",\n  \"set\": \"")
				.append(set.id()).append("\",\n  \"summary\": \"A short summary of what is to be built.\",\n")
				.append("  \"answers\": [\n    { \"id\": \"").append(set.questions().get(0).id())
				.append("\", \"question\": \"The question as asked.\", \"answer\": \"The person's answer.\" }\n")
				.append("  ]\n}\n```\n");
		return section.toString();
	}

	/**
	 * The section guiding the AI once the requirements are written.
	 */
	static String buildingSection(String id) {
		return "## This change\n\nThis change is `" + id + "`. Its requirements are in `" + CHANGES + "/" + id + "/"
				+ REQUIREMENTS_FILE + "`. Build what they ask for, and ask the person when something is unclear.\n\n"
				+ "The person watches each turn, so they know it is working. " + Release.NARRATE + "\n";
	}

	/**
	 * The section guiding the AI while the change is released.
	 */
	static String releasingSection(String id) {
		return "## This change\n\nThis change is `" + id + "`, being released. Its requirements are in `" + CHANGES
				+ "/" + id + "/" + REQUIREMENTS_FILE
				+ "`. Office Assistant asks for each stage of the release in turn, as At the release says.\n";
	}

	/**
	 * Writes the section into <code>AGENTS.md</code>, in place of the one before,
	 * keeping the rest.
	 */
	static void writeSection(Path folder, String section) throws IOException {
		Path file = folder.resolve(AGENTS_FILE);
		String agents = Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
		String marked = SECTION_START + "\n" + section + SECTION_END;
		int start = agents.indexOf(SECTION_START);
		int end = agents.indexOf(SECTION_END);
		String updated;
		if ((start >= 0) && (end > start)) {
			updated = agents.substring(0, start) + marked + agents.substring(end + SECTION_END.length());
		} else {
			updated = agents + ((agents.isEmpty() || agents.endsWith("\n\n")) ? "" : agents.endsWith("\n") ? "\n" : "\n\n")
					+ marked + "\n";
		}
		Files.writeString(file, updated, StandardCharsets.UTF_8);
	}

	private static String lowerFirst(String text) {
		return text.isEmpty() ? text : Character.toLowerCase(text.charAt(0)) + text.substring(1);
	}

}
