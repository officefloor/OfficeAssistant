package net.officefloor.assistant;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers <code>/api/examples</code>: the example files the person gives while
 * prototyping, kept by {@link ExampleFiles}.
 * <p>
 * The web server accepts only small requests, so a file is sent in parts, as a
 * recording is, and kept once its last part arrives.
 *
 * @author Daniel Sagenschneider
 */
public class ExamplesLogic {

	/**
	 * Most files being sent at once.
	 */
	static final int MAX_UPLOADS = 8;

	/**
	 * How long a file being sent may wait for its next part.
	 */
	static final Duration UNSENT = Duration.ofMinutes(5);

	/**
	 * A file being sent.
	 */
	private static class Upload {

		private final String name;

		private final ByteArrayOutputStream content = new ByteArrayOutputStream();

		private volatile Instant sent = Instant.now();

		private Upload(String name) {
			this.name = name;
		}
	}

	/**
	 * Files being sent, by identifier.
	 */
	private static final Map<String, Upload> uploads = new ConcurrentHashMap<>();

	/**
	 * What the page is told of the files.
	 *
	 * @param files {@link ExampleFiles.File} instances.
	 */
	public record View(List<ExampleFiles.File> files) {
	}

	/**
	 * What the page is told of a part sent.
	 *
	 * @param status {@link ExampleFiles#SAVED} once kept, else <code>null</code>
	 *               while more parts are to come.
	 * @param id     Identifier to send the next part with.
	 * @param file   {@link ExampleFiles.File} once kept.
	 */
	public record Sent(String status, String id, ExampleFiles.File file) {
	}

	/**
	 * Answers <code>GET /api/examples</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getExamples(ServerHttpConnection connection) throws IOException {
		ExampleFiles examples = ExampleFiles.get();
		AiSessionLogic.writeJson(connection, 200, new View(examples.list(examples.project().folder())));
	}

	/**
	 * Answers <code>POST /api/examples</code>: takes the next part of a file,
	 * keeping it once its last part arrives.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to read or write.
	 */
	public void addExample(ServerHttpConnection connection) throws IOException {
		Instant now = Instant.now();
		uploads.values().removeIf((upload) -> upload.sent.plus(UNSENT).isBefore(now));
		byte[] part = connection.getRequest().getEntity().readAllBytes();
		ExampleFiles examples = ExampleFiles.get();
		Path folder = examples.project().folder();
		if ((folder == null) || ((examples.project().prototyping() == null) && !examples.project().isReleased())) {
			failure(connection, 409, ExampleFiles.NOT_PROTOTYPING,
					"Files are given while your change is being tried, or before you ask for the next.");
			return;
		}
		String id = AiSessionLogic.query(connection, "upload");
		Upload upload;
		if (id == null) {
			String name = ExampleFiles.name(AiSessionLogic.query(connection, "name"));
			if (name == null) {
				failure(connection, 400, ExampleFiles.NOT_NAMED, "That file needs a name.");
				return;
			}
			if (uploads.size() >= MAX_UPLOADS) {
				failure(connection, 503, ExampleFiles.FAILED, "Too many files are being given. Wait, then try again.");
				return;
			}
			id = UUID.randomUUID().toString().replace("-", "");
			upload = new Upload(name);
			uploads.put(id, upload);
		} else {
			upload = uploads.get(id);
			if (upload == null) {
				failure(connection, 404, ExampleFiles.NOT_FOUND, "That file was not being given. Give it again.");
				return;
			}
		}
		boolean last = "true".equals(AiSessionLogic.query(connection, "last"));
		synchronized (upload) {
			if ((upload.content.size() + part.length) > ExampleFiles.MAX_FILE) {
				uploads.remove(id);
				failure(connection, 413, ExampleFiles.TOO_LARGE, "That file is larger than 10 MB, so can not be given.");
				return;
			}
			upload.content.write(part, 0, part.length);
			upload.sent = now;
			if (!last) {
				AiSessionLogic.writeJson(connection, 200, new Sent(null, id, null));
				return;
			}
			uploads.remove(id);
			try {
				ExampleFiles.File file = examples.save(folder, upload.name, upload.content.toByteArray());
				AiSessionLogic.writeJson(connection, 200, new Sent(ExampleFiles.SAVED, null, file));
			} catch (IOException ex) {
				failure(connection, 500, ExampleFiles.FAILED, "That file could not be kept. Try again.");
			}
		}
	}

	/**
	 * Answers <code>DELETE /api/examples</code>: removes a file the person gave.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void removeExample(ServerHttpConnection connection) throws IOException {
		ExampleFiles examples = ExampleFiles.get();
		String name = AiSessionLogic.query(connection, "name");
		if ((name == null) || !examples.remove(examples.project().folder(), name)) {
			failure(connection, 404, ExampleFiles.NOT_FOUND, "There is no such file.");
			return;
		}
		connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
	}

	private static void failure(ServerHttpConnection connection, int status, String reason, String message)
			throws IOException {
		AiSessionLogic.writeJson(connection, status, Map.of("status", reason, "message", message));
	}

}
