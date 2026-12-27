package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the {@link Questions}, read from a file as locally, and kept for when
 * offline.
 *
 * @author Daniel Sagenschneider
 */
public class QuestionsTest {

	/**
	 * Questions in the format published, as in OfficeBootstrap's
	 * <code>site/questions.json</code>.
	 */
	static final String QUESTIONS = """
			{
				"version": 1,
				"sets": {
					"project": {
						"title": "A new project",
						"guidance": [ "Ask one question at a time." ],
						"questions": [
							{ "id": "business", "text": "What does your business do?" },
							{ "id": "name", "text": "What would you like to call it?" }
						]
					},
					"change": {
						"title": "A change",
						"guidance": [ "Skip what is already clear." ],
						"questions": [
							{ "id": "what", "text": "What would you like added, changed or fixed?" },
							{ "id": "example", "text": "Can you give an example?" }
						]
					}
				}
			}
			""";

	@TempDir
	Path folder;

	@TempDir
	Path home;

	@Test
	public void readsEachSet() throws Exception {
		Path file = this.folder.resolve("questions.json");
		Files.writeString(file, QUESTIONS);
		Questions questions = new Questions(file.toString(), this.home);

		Questions.Set project = questions.get(Questions.PROJECT);
		assertEquals("A new project", project.title());
		assertEquals(List.of("Ask one question at a time."), project.guidance());
		assertEquals(List.of("business", "name"), project.questions().stream().map(Questions.Question::id).toList());
		assertEquals(List.of("business"),
				project.without(Questions.NAME).questions().stream().map(Questions.Question::id).toList());

		Questions.Set change = questions.get(Questions.CHANGE);
		assertEquals("What would you like added, changed or fixed?", change.questions().get(0).text());
	}

	@Test
	public void keptForWhenOffline() throws Exception {
		Path file = this.folder.resolve("questions.json");
		Files.writeString(file, QUESTIONS);
		Questions questions = new Questions(file.toString(), this.home);
		assertNotNull(questions.get(Questions.PROJECT));

		// Gone, as when offline, so the copy kept is used
		Files.delete(file);
		assertEquals("A new project", questions.get(Questions.PROJECT).title());
		assertNotNull(Files.readString(this.home.resolve(Questions.KEPT_FILE)));
	}

	@Test
	public void noneWithoutQuestionsOrCopy() {
		assertNull(new Questions(this.folder.resolve("missing.json").toString(), this.home).get(Questions.PROJECT));
		assertNull(new Questions("http://insecure.example/questions.json", this.home).get(Questions.PROJECT),
				"Only over HTTPS");
	}

	@Test
	public void refusesAnotherFormat() {
		assertNull(Questions.parse(QUESTIONS.replace("\"version\": 1", "\"version\": 2"), Questions.PROJECT),
				"A later format needs a later Office Assistant");
		assertNull(Questions.parse(QUESTIONS, "unknown"));
		assertNull(Questions.parse(QUESTIONS.replace("\"id\": \"what\"", "\"id\": \"example\""), Questions.CHANGE),
				"Repeated question");
		assertNull(Questions.parse("not json", Questions.PROJECT));
	}

	@Test
	public void aBadDownloadKeepsTheGoodCopy() throws Exception {
		Path file = this.folder.resolve("questions.json");
		Files.writeString(file, QUESTIONS);
		Questions questions = new Questions(file.toString(), this.home);
		assertNotNull(questions.get(Questions.PROJECT));

		// A later format, which this OfficeAssistant can not read
		Files.writeString(file, QUESTIONS.replace("\"version\": 1", "\"version\": 2"));
		assertEquals("A new project", questions.get(Questions.PROJECT).title());
	}

}
