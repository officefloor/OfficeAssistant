package net.officefloor.assistant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import net.officefloor.server.http.ServerHttpConnection;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Answers <code>/api/tests</code>: how far the application's tests have got as
 * they run, so the page shows them in the conversation, where they ran.
 * <p>
 * OfficeBuild's MCP server writes it into {@link #FOLDER}, given to it with
 * <code>--tests</code>. The person is shown tests, never what part of the
 * application each tests: one bar for the tests whose total is known from the
 * start, the black box tests, and a count going up for the rest, the Java
 * tests, whose total is not.
 *
 * @author Daniel Sagenschneider
 */
public class TestsLogic {

	/**
	 * Folder OfficeBuild writes how far the tests have got into.
	 */
	static final Path FOLDER = Path.of(System.getProperty("java.io.tmpdir"), "officeassistant-tests");

	/**
	 * Tests of a total known from the start, shown as a bar.
	 *
	 * @param total   Tests to run.
	 * @param passed  Tests passed.
	 * @param failed  Tests failing.
	 * @param skipped Tests skipped.
	 */
	public record Known(int total, int passed, int failed, int skipped) {
	}

	/**
	 * Tests counted as they run, as their total is not known.
	 *
	 * @param passed Tests passed.
	 * @param failed Tests failing.
	 */
	public record Counted(int passed, int failed) {
	}

	/**
	 * What the page is told.
	 *
	 * @param run     Identifier of the run, or <code>null</code> if none has run.
	 * @param kind    <code>change</code>, or <code>before</code> as the tests run
	 *                against the code from before the change.
	 * @param state   <code>running</code>, <code>passed</code> or
	 *                <code>failed</code>.
	 * @param known   {@link Known}, or <code>null</code> until they start.
	 * @param counted {@link Counted}.
	 */
	public record View(String run, String kind, String state, Known known, Counted counted) {
	}

	private static final View NONE = new View(null, null, null, null, null);

	private static final ObjectMapper MAPPER = new ObjectMapper();

	/**
	 * Reads how far the tests have got.
	 *
	 * @param folder Folder OfficeBuild writes into.
	 * @return {@link View}.
	 */
	static View read(Path folder) {
		JsonNode tests = json(folder.resolve("tests.json"));
		if (tests == null) {
			return NONE;
		}
		String run = tests.path("run").asString("");
		if (run.isEmpty()) {
			return NONE;
		}
		JsonNode java = tests.path("java");
		Known known = null;
		JsonNode blackBox = json(folder.resolve("blackbox.json"));
		if ((blackBox != null) && run.equals(blackBox.path("run").asString(""))) {
			known = new Known(blackBox.path("total").asInt(0), blackBox.path("passed").asInt(0),
					blackBox.path("failed").asInt(0), blackBox.path("skipped").asInt(0));
		}
		return new View(run, tests.path("kind").asString("change"), tests.path("state").asString("running"), known,
				new Counted(java.path("passed").asInt(0), java.path("failed").asInt(0)));
	}

	private static JsonNode json(Path file) {
		try {
			return Files.isRegularFile(file) ? MAPPER.readTree(Files.readString(file)) : null;
		} catch (IOException | RuntimeException ex) {
			return null; // being written, so read next time
		}
	}

	/**
	 * Answers <code>GET /api/tests</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getTests(ServerHttpConnection connection) throws IOException {
		AiSessionLogic.writeJson(connection, 200, read(FOLDER));
	}

}
