package net.officefloor.assistant;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * <p>
 * The questions the AI works through with the person before a change is built:
 * a new project's, and a lighter set for each change after the first release.
 * <p>
 * They are downloaded, so they can be improved without a release of
 * OfficeAssistant. Each set holds its guidance for the AI, as the two are
 * changed together. The last good copy is kept, for when the computer is
 * offline. Nothing about the person is sent.
 *
 * @author Daniel Sagenschneider
 */
public class Questions {

	/**
	 * Environment variable with where the questions are: an address over HTTPS,
	 * or a file.
	 */
	public static final String VARIABLE = "OFFICEASSISTANT_QUESTIONS";

	/**
	 * Format of the questions this OfficeAssistant reads.
	 */
	public static final int VERSION = 1;

	/**
	 * Set for a new project's first change.
	 */
	public static final String PROJECT = "project";

	/**
	 * Set for each change after the first release.
	 */
	public static final String CHANGE = "change";

	/**
	 * Question asking a new project's name, which it is renamed from.
	 */
	public static final String NAME = "name";

	/**
	 * Where the last good copy is kept, in the person's settings.
	 */
	static final String KEPT_FILE = ".officeassistant/questions.json";

	/**
	 * Longest to wait for the questions to download.
	 */
	private static final Duration TIMEOUT = Duration.ofSeconds(20);

	/**
	 * Largest questions file accepted.
	 */
	private static final int MAX_SIZE = 256 * 1024;

	/**
	 * Format of a question's identifier.
	 */
	private static final Pattern ID = Pattern.compile("[a-z][a-z0-9]*");

	/**
	 * JSON mapper.
	 */
	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * A question.
	 *
	 * @param id   Identifier, such as <code>name</code>.
	 * @param text Question, in plain words.
	 */
	public record Question(String id, String text) {
	}

	/**
	 * A set of questions.
	 *
	 * @param id        Identifier: {@link #PROJECT} or {@link #CHANGE}.
	 * @param title     Title.
	 * @param guidance  How the AI works through them, a line each.
	 * @param questions {@link Question} instances, in order.
	 */
	public record Set(String id, String title, List<String> guidance, List<Question> questions) {

		/**
		 * Obtains this set without a question, such as the name of a project the
		 * person already named.
		 *
		 * @param id Identifier of the question.
		 * @return This set without it.
		 */
		public Set without(String id) {
			return new Set(this.id, this.title, this.guidance,
					this.questions.stream().filter((question) -> !question.id().equals(id)).toList());
		}
	}

	/**
	 * Obtains where the questions are, as the configuration gave them.
	 *
	 * @return {@link Questions}, or <code>null</code> if not given.
	 */
	public static Questions of() {
		String location = System.getenv(VARIABLE);
		return ((location == null) || location.isBlank()) ? null
				: new Questions(location.strip(), Path.of(System.getProperty("user.home")));
	}

	/**
	 * Where the questions are: an address over HTTPS, or a file.
	 */
	private final String location;

	/**
	 * Person's settings folder.
	 */
	private final Path home;

	/**
	 * Instantiate.
	 *
	 * @param location Where the questions are: an address over HTTPS, or a file.
	 * @param home     Person's settings folder, where the last good copy is kept.
	 */
	public Questions(String location, Path home) {
		this.location = location;
		this.home = home;
	}

	/**
	 * Obtains a set of the questions, downloading them afresh.
	 *
	 * @param id Identifier of the set: {@link #PROJECT} or {@link #CHANGE}.
	 * @return {@link Set}, or <code>null</code> if neither they nor a kept copy
	 *         can be read.
	 */
	public Set get(String id) {
		Path kept = this.home.resolve(KEPT_FILE);
		String fetched = this.fetch();
		if (fetched != null) {
			Set set = parse(fetched, id);
			if (set != null) {
				this.keep(kept, fetched);
				return set;
			}
		}
		// Offline, or a format this OfficeAssistant can not read
		try {
			return Files.isRegularFile(kept) ? parse(Files.readString(kept, StandardCharsets.UTF_8), id) : null;
		} catch (IOException ex) {
			return null;
		}
	}

	/**
	 * Reads the questions from where they are.
	 */
	private String fetch() {
		try {
			if (this.location.startsWith("https://")) {
				HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT)
						.followRedirects(HttpClient.Redirect.NORMAL).build();
				HttpResponse<byte[]> response = client.send(
						HttpRequest.newBuilder(URI.create(this.location)).timeout(TIMEOUT).GET().build(),
						HttpResponse.BodyHandlers.ofByteArray());
				if ((response.statusCode() != 200) || (response.body().length > MAX_SIZE)
						|| !response.uri().getScheme().equals("https")) {
					return null;
				}
				return new String(response.body(), StandardCharsets.UTF_8);
			} else if (!this.location.contains("://")) {
				Path file = Path.of(this.location);
				if (!Files.isRegularFile(file) || (Files.size(file) > MAX_SIZE)) {
					return null;
				}
				return Files.readString(file, StandardCharsets.UTF_8);
			}
			return null;
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return null;
		} catch (Exception ex) {
			return null;
		}
	}

	/**
	 * Keeps the last good copy, written whole so a half written copy is never
	 * read.
	 */
	private void keep(Path kept, String json) {
		try {
			Files.createDirectories(kept.getParent());
			Path writing = kept.resolveSibling(kept.getFileName() + ".writing");
			Files.writeString(writing, json, StandardCharsets.UTF_8);
			Files.move(writing, kept, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException ex) {
			// Only means there is no copy for when offline
		}
	}

	/**
	 * Reads a set from the questions.
	 *
	 * @param json Questions.
	 * @param id   Identifier of the set.
	 * @return {@link Set}, or <code>null</code> if not valid.
	 */
	static Set parse(String json, String id) {
		try {
			JsonNode root = mapper.readTree(json);
			if (root.path("version").asInt(-1) != VERSION) {
				return null;
			}
			JsonNode set = root.path("sets").path(id);
			String title = set.path("title").asString("");
			if (title.isBlank()) {
				return null;
			}
			List<String> guidance = new ArrayList<>();
			for (JsonNode line : set.path("guidance")) {
				if (!line.isString() || line.stringValue().isBlank()) {
					return null;
				}
				guidance.add(line.stringValue());
			}
			List<Question> questions = new ArrayList<>();
			java.util.Set<String> ids = new HashSet<>();
			for (JsonNode question : set.path("questions")) {
				String questionId = question.path("id").asString("");
				String text = question.path("text").asString("");
				if (!ID.matcher(questionId).matches() || text.isBlank() || !ids.add(questionId)) {
					return null;
				}
				questions.add(new Question(questionId, text));
			}
			if (guidance.isEmpty() || questions.isEmpty()) {
				return null;
			}
			return new Set(id, title, List.copyOf(guidance), List.copyOf(questions));
		} catch (Exception ex) {
			return null;
		}
	}

}
