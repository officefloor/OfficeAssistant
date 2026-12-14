package net.officefloor.assistant;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;

import net.officefloor.build.mcp.Seeding;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers <code>/api/projects</code>: the person's projects, starting a new
 * one, and choosing which to work on.
 * <p>
 * Every answer is a status or a fixed reason. The page chooses the words.
 *
 * @author Daniel Sagenschneider
 */
public class ProjectsLogic {

	/**
	 * Largest request accepted.
	 */
	private static final int MAX_REQUEST = 4 * 1024;

	/**
	 * JSON mapper.
	 */
	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * Reason a project can not be started or chosen while a change is released.
	 */
	static final String RELEASING = "releasing";

	/**
	 * Answers <code>GET /api/projects</code>. The first time, this seeds the
	 * first project.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getProjects(ServerHttpConnection connection) throws IOException {
		AiSessionLogic.writeJson(connection, 200, Projects.get().view());
		// Once connected after starting, the prototype takes in what went live meanwhile
		Release.get().syncPrototype(Projects.get().activeFolder(), AiSessionLogic::isAnyTurnRunning);
	}

	/**
	 * Answers <code>POST /api/projects</code>: starts a new project, named by
	 * the person. Answers <code>202</code> once seeding has started.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void startProject(ServerHttpConnection connection) throws IOException {
		String name = name(connection);
		if (Release.get().isRunning()) {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", RELEASING));
			return;
		}
		Seeding.Status status = Projects.get().start(name);
		if (status == Seeding.Status.SEEDED) {
			connection.getResponse().setStatus(HttpStatus.ACCEPTED);
		} else {
			reason(connection, (status == Seeding.Status.NAME_NOT_VALID) ? 400 : 409, status);
		}
	}

	/**
	 * Answers <code>POST /api/projects/active</code>: works on another project.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void activateProject(ServerHttpConnection connection) throws IOException {
		String name = name(connection);
		if (Release.get().isRunning()) {
			// OfficeBuild's MCP server stays in the project being released
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", RELEASING));
			return;
		}
		if (Projects.get().activate(name)) {
			connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
		} else {
			reason(connection, 404, Seeding.Status.NOT_FOUND);
		}
	}

	/**
	 * Answers <code>POST /api/projects/retry</code>: tries seeding the first
	 * project again, after it failed.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 */
	public void retry(ServerHttpConnection connection) {
		Projects.get().retry();
		connection.getResponse().setStatus(HttpStatus.ACCEPTED);
	}

	/**
	 * Answers <code>POST /api/changes</code>: starts a change to the project
	 * worked on, after a release, with its questions. Answers <code>201</code>
	 * once started, else a status and its fixed reason.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void startChange(ServerHttpConnection connection) throws IOException {
		Change.Status status = Projects.get().startChange();
		switch (status) {
		case STARTED:
			connection.getResponse().setStatus(HttpStatus.CREATED);
			break;
		case ALREADY_STARTED:
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", reason(status)));
			break;
		default:
			AiSessionLogic.writeJson(connection, 503, Map.of("reason", reason(status)));
			break;
		}
	}

	private static String reason(Change.Status status) {
		return status.name().toLowerCase(Locale.ROOT);
	}

	/**
	 * Reads the project's name from the request.
	 */
	private static String name(ServerHttpConnection connection) throws IOException {
		byte[] body = connection.getRequest().getEntity().readNBytes(MAX_REQUEST + 1);
		if (body.length > MAX_REQUEST) {
			return null;
		}
		try {
			JsonNode name = mapper.readTree(body).get("name");
			return ((name != null) && name.isString()) ? name.stringValue() : null;
		} catch (Exception ex) {
			return null;
		}
	}

	/**
	 * Answers with a status and its fixed reason.
	 */
	private static void reason(ServerHttpConnection connection, int status, Seeding.Status reason)
			throws IOException {
		AiSessionLogic.writeJson(connection, status, Map.of("reason", reason.name().toLowerCase(Locale.ROOT)));
	}

}
