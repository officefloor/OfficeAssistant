package net.officefloor.assistant;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

import net.officefloor.server.http.HttpStatus;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers <code>/api/release</code>: the release run of the change being
 * prototyped.
 * <p>
 * Every answer is a stage, an outcome or a fixed status. The page chooses the
 * words.
 *
 * @author Daniel Sagenschneider
 */
public class ReleaseLogic {

	/**
	 * Value of <code>large</code> once the person was warned and went on.
	 */
	private static final String LARGE_WANTED = "wanted";

	/**
	 * Reason a release does not start while the application is being removed
	 * from AWS.
	 */
	static final String REMOVING_FROM_AWS = "removing_from_aws";

	/**
	 * Value of <code>take</code> once the person chose to release the change in
	 * place of another being released.
	 */
	private static final String TAKE_WANTED = "wanted";

	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * Answers <code>POST /api/release</code>: starts releasing the change being
	 * prototyped, or carries on a paused release. Answers <code>202</code> once
	 * started, else a status and its fixed reason.
	 * <p>
	 * A large change is answered <code>large_change</code>, with its lines and
	 * the lines warned at, so the person is warned first. Then
	 * <code>?large=wanted</code> starts it.
	 * <p>
	 * Another change being released is answered <code>release_held</code>, with
	 * its summary when written, so the person is asked whether to release this
	 * one in its place. Then <code>?take=wanted</code> starts it. One deploying
	 * is answered <code>release_deploying</code>, and never taken.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void startRelease(ServerHttpConnection connection) throws IOException {
		String project = Projects.get().getActive();
		Path folder = Projects.get().activeFolder();
		if ((project == null) || (folder == null)) {
			reason(connection, 409, Release.Status.NOT_PROTOTYPING);
			return;
		}
		if (AwsRemoval.get().isRemoving()) {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", REMOVING_FROM_AWS));
			return;
		}
		boolean isLargeWanted = LARGE_WANTED.equals(AiSessionLogic.query(connection, "large"));
		boolean isTakeWanted = TAKE_WANTED.equals(AiSessionLogic.query(connection, "take"));
		Release.Status status = Release.get().start(folder, project, isLargeWanted, isTakeWanted);
		switch (status) {
		case STARTED:
			connection.getResponse().setStatus(HttpStatus.ACCEPTED);
			break;
		case LARGE_CHANGE:
			Release.Size size;
			try {
				size = Release.get().size(new Git(folder));
			} catch (Git.GitException ex) {
				reason(connection, 503, Release.Status.FAILED);
				return;
			}
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", lower(status), "lines", size.lines(),
					"warnAt", size.warnAt()));
			break;
		case RELEASE_HELD:
			Release.Held held = Release.get().held();
			Map<String, Object> answer = new java.util.LinkedHashMap<>();
			answer.put("reason", lower(status));
			answer.put("summary", (held != null) ? held.summary() : null);
			AiSessionLogic.writeJson(connection, 409, answer);
			break;
		case FAILED:
			reason(connection, 503, status);
			break;
		default:
			reason(connection, 409, status);
			break;
		}
	}

	/**
	 * Answers <code>DELETE /api/release</code>: cancels releasing the change,
	 * going back to prototyping. Answers <code>202</code> once cancelling, else a
	 * status and its fixed reason.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void cancelRelease(ServerHttpConnection connection) throws IOException {
		String project = Projects.get().getActive();
		Path folder = Projects.get().activeFolder();
		if ((project == null) || (folder == null)) {
			reason(connection, 409, Release.Status.NOT_RELEASING);
			return;
		}
		Release.Status status = Release.get().cancel(folder, project);
		switch (status) {
		case CANCELLING:
			connection.getResponse().setStatus(HttpStatus.ACCEPTED);
			break;
		case FAILED:
			reason(connection, 503, status);
			break;
		default:
			reason(connection, 409, status);
			break;
		}
	}

	/**
	 * Answers <code>GET /api/release</code>: the stage, the try, and the outcome
	 * with its status.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getRelease(ServerHttpConnection connection) throws IOException {
		String project = Projects.get().getActive();
		Path folder = Projects.get().activeFolder();
		Release.View view = ((project == null) || (folder == null))
				? new Release.View(0, null, 0, Release.Outcome.NONE.name().toLowerCase(Locale.ROOT), null, null)
				: Release.get().view(folder, project);
		AiSessionLogic.writeJson(connection, 200, view);
	}

	/**
	 * Answers <code>GET /api/release/review</code>: what final review shows of
	 * the release.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getReview(ServerHttpConnection connection) throws IOException {
		Path folder = Projects.get().activeFolder();
		Release.Review review = (folder == null) ? null : Release.get().reviewOf(folder);
		if (review == null) {
			reason(connection, 409, Release.Status.NOT_RELEASING);
			return;
		}
		AiSessionLogic.writeJson(connection, 200, review);
	}

	/**
	 * Answers <code>POST /api/release/region</code>: the person chose the Region
	 * the application runs in, <code>{"region":"ap-southeast-2"}</code>, while
	 * going live waits for it. Answers <code>204</code> once chosen, so going
	 * live carries on when connected to AWS, else a status and its fixed
	 * reason.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void chooseRegion(ServerHttpConnection connection) throws IOException {
		Path folder = Projects.get().activeFolder();
		if (folder == null) {
			reason(connection, 409, Release.Status.NOT_RELEASING);
			return;
		}
		String region;
		try {
			region = mapper.readTree(connection.getRequest().getEntity().readAllBytes()).path("region").asString("");
		} catch (JacksonException ex) {
			region = "";
		}
		Release.Status status = Release.get().chooseRegion(folder, region);
		switch (status) {
		case STARTED:
			connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
			break;
		case FAILED:
			reason(connection, 400, status);
			break;
		default:
			reason(connection, 409, status);
			break;
		}
	}

	/**
	 * Most characters of advice asked for.
	 */
	static final int MAX_ADVICE = 4000;

	/**
	 * Answers <code>POST /api/release/advice</code>: the person asks the AI for
	 * advice while going live, <code>{"text":"..."}</code>, typed or spoken.
	 * Answers <code>202</code> once asked, the AI's answer then shown with what
	 * the release says, else <code>409</code> with the fixed reason
	 * <code>not_going_live</code> or <code>advising</code>, or <code>400</code>
	 * with <code>failed</code> when nothing is asked.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void askAdvice(ServerHttpConnection connection) throws IOException {
		String project = Projects.get().getActive();
		String text;
		try {
			text = mapper.readTree(connection.getRequest().getEntity().readAllBytes()).path("text").asString("");
		} catch (JacksonException ex) {
			text = "";
		}
		if (text.isBlank() || (text.length() > MAX_ADVICE)) {
			AiSessionLogic.writeJson(connection, 400, Map.of("reason", "failed"));
			return;
		}
		String refused = (project == null) ? Release.NOT_GOING_LIVE : Release.get().advise(project, text);
		if (refused != null) {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", refused));
			return;
		}
		connection.getResponse().setStatus(HttpStatus.ACCEPTED);
	}

	/**
	 * Answers <code>GET /api/release/live</code>: where the application is live,
	 * <code>{"address":"https://..."}</code>, or <code>404</code> when not
	 * known.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getLive(ServerHttpConnection connection) throws IOException {
		Path folder = Projects.get().activeFolder();
		Release.Deployed deployed = (folder == null) ? null : Release.deployed(folder);
		if (deployed == null) {
			connection.getResponse().setStatus(HttpStatus.NOT_FOUND);
			return;
		}
		java.util.Map<String, Object> live = new java.util.LinkedHashMap<>();
		live.put("address", deployed.address());
		live.put("administratorNeeded", deployed.isAdministratorNeeded());
		AiSessionLogic.writeJson(connection, 200, live);
	}

	/**
	 * Answers <code>POST /api/release/administrator</code>: the person typed the
	 * first administrator of the live application,
	 * <code>{"username":"owner","password":"..."}</code>. The password is never
	 * written down, nor seen by the AI. Answers <code>204</code> once added,
	 * else its fixed reason: <code>weak_password</code>,
	 * <code>no_username</code>, <code>not_connected</code>,
	 * <code>not_needed</code> or <code>failed</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void addAdministrator(ServerHttpConnection connection) throws IOException {
		Path folder = Projects.get().activeFolder();
		if (folder == null) {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", Release.NOT_NEEDED));
			return;
		}
		String username;
		String password;
		try {
			tools.jackson.databind.JsonNode body = mapper.readTree(connection.getRequest().getEntity().readAllBytes());
			username = body.path("username").asString("").strip();
			password = body.path("password").asString("");
		} catch (JacksonException ex) {
			username = "";
			password = "";
		}
		String status = Release.get().addAdministrator(folder, username, password);
		if (Release.ADDED.equals(status)) {
			connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
		} else {
			AiSessionLogic.writeJson(connection,
					Release.WEAK_PASSWORD.equals(status) || Release.NO_USERNAME.equals(status) ? 400 : 409,
					Map.of("reason", status));
		}
	}

	/**
	 * Answers <code>GET /api/release/secrets</code>: each secret, or file, of a
	 * service outside AWS that going live is paused for,
	 * <code>{"needs":[{"component":"google","id":"client-secret","kind":"secret","description":"..."}]}</code>,
	 * none when none are needed. Never a value.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getSecrets(ServerHttpConnection connection) throws IOException {
		Path folder = Projects.get().activeFolder();
		java.util.List<Map<String, Object>> needs = new java.util.ArrayList<>();
		if (folder != null) {
			for (Release.Live.Need need : Release.secretsNeeded(folder)) {
				needs.add(Map.of("component", need.component(), "id", need.id(), "kind", need.kind(), "description",
						need.description()));
			}
		}
		AiSessionLogic.writeJson(connection, 200, Map.of("needs", needs));
	}

	/**
	 * Answers <code>POST /api/release/secret</code>: the person typed a secret,
	 * <code>{"component":"google","need":"client-secret","secret":"..."}</code>,
	 * or gave a file, its bytes in Base64 as <code>file</code>. It goes straight
	 * to their AWS account, never written down here, nor seen by the AI.
	 * Answers <code>204</code> once saved, else its fixed reason:
	 * <code>not_valid</code>, with a <code>message</code> in plain words,
	 * <code>not_needed</code>, <code>not_connected</code> or
	 * <code>failed</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void provideSecret(ServerHttpConnection connection) throws IOException {
		Path folder = Projects.get().activeFolder();
		if (folder == null) {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", Release.NOT_NEEDED));
			return;
		}
		String component = "";
		String need = "";
		String secret = null;
		byte[] file = null;
		try {
			tools.jackson.databind.JsonNode body = mapper.readTree(connection.getRequest().getEntity().readAllBytes());
			component = body.path("component").asString("");
			need = body.path("need").asString("");
			if (body.hasNonNull("secret")) {
				secret = body.path("secret").asString("");
			}
			if (body.hasNonNull("file")) {
				file = java.util.Base64.getDecoder().decode(body.path("file").asString(""));
			}
		} catch (JacksonException | IllegalArgumentException ex) {
			AiSessionLogic.writeJson(connection, 400,
					Map.of("reason", Release.NOT_VALID, "message", "That could not be read. Try again"));
			return;
		}
		Release.Live.Saved saved = Release.get().provideSecret(folder, component, need, secret, file);
		if (Release.SAVED.equals(saved.status())) {
			connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
		} else if (Release.NOT_VALID.equals(saved.status())) {
			AiSessionLogic.writeJson(connection, 400, Map.of("reason", Release.NOT_VALID, "message",
					(saved.message() == null) ? "That is not valid" : saved.message()));
		} else {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", saved.status()));
		}
	}

	private static void reason(ServerHttpConnection connection, int status, Release.Status reason)
			throws IOException {
		AiSessionLogic.writeJson(connection, status, Map.of("reason", lower(reason)));
	}

	private static String lower(Release.Status status) {
		return status.name().toLowerCase(Locale.ROOT);
	}

}
