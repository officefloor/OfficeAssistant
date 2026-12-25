package net.officefloor.assistant;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.List;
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
			// Who started it, and when, so the person can ask them, or know it was
			// them on another computer, before deciding to take it
			answer.put("person", (held != null) ? held.person() : null);
			answer.put("you", (held != null) && (held.person() != null)
					&& held.person().equals(Person.of().name()));
			answer.put("started", (held != null) ? held.started() : null);
			answer.put("stage", (held != null) ? held.stage() : null);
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
		// Release waits while the project changes by itself, so it is never refused
		String waiting = Release.get().isSyncing() ? Release.TAKING_IN
				: AwsRemoval.get().isRemoving() ? REMOVING_FROM_AWS : null;
		AiSessionLogic.writeJson(connection, 200, view.waitingFor(waiting));
	}

	/**
	 * Answers <code>GET /api/release/newer</code>: whether a newer OfficeAssistant
	 * is out, as {@link NewerVersion#check()}, asked once OfficeAssistant itself
	 * failed releasing.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getNewer(ServerHttpConnection connection) throws IOException {
		AiSessionLogic.writeJson(connection, 200, Map.of("newer", NewerVersion.of().check()));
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
	 * <code>{"address":"https://..."}</code>, and as <code>domainAsked</code>
	 * whether the next release asks again where it is found, or
	 * <code>404</code> when not known.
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
		live.put("domainAsked", Release.isDomainAsked(folder));
		AiSessionLogic.writeJson(connection, 200, live);
	}

	/**
	 * Answers <code>GET /api/release/administrator/ways</code>: the ways the
	 * live application has of making an administrator, as its plug ins declare
	 * them,
	 * <code>{"status":"read","ways":[{"id":"password","label":"User name and password","fields":[{"name":"user.username","label":"User name","secret":false}]},{"id":"google","label":"Google","signIn":true,"fields":[]}]}</code>,
	 * none when it has no way of signing in. The status is otherwise
	 * <code>not_deployed</code>, <code>not_connected</code> or
	 * <code>failed</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getAdministratorWays(ServerHttpConnection connection) throws IOException {
		Path folder = Projects.get().activeFolder();
		if (folder == null) {
			AiSessionLogic.writeJson(connection, 200, Map.of("status", Release.NOT_DEPLOYED, "ways", List.of()));
			return;
		}
		Release.Live.Ways ways = Release.get().administratorWays(folder);
		List<Map<String, Object>> listed = new java.util.ArrayList<>();
		for (Release.Live.AdministratorWay way : ways.ways()) {
			List<Map<String, Object>> fields = new java.util.ArrayList<>();
			for (Release.Live.AdministratorField field : way.fields()) {
				fields.add(Map.of("name", field.name(), "label", field.label(), "secret", field.isSecret()));
			}
			listed.add(Map.of("id", way.id(), "label", way.label(), "signIn", way.signInAddress() != null, "fields",
					fields));
		}
		AiSessionLogic.writeJson(connection, 200, Map.of("status", ways.status(), "ways", listed));
	}

	/**
	 * Answers <code>POST /api/release/administrator/sign-in</code>: opens the
	 * web window at a way's sign in, <code>{"way":"google"}</code>, for the
	 * person to sign in to the live application. Answers <code>204</code> once
	 * opened, else its fixed reason.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void openAdministratorSignIn(ServerHttpConnection connection) throws IOException {
		Path folder = Projects.get().activeFolder();
		String way = "";
		try {
			way = mapper.readTree(connection.getRequest().getEntity().readAllBytes()).path("way").asString("");
		} catch (JacksonException ex) {
			// No way given
		}
		String status = (folder == null) ? Release.NOT_DEPLOYED : Release.get().openSignIn(folder, way);
		if (Release.OPENED.equals(status)) {
			connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
		} else {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", status));
		}
	}

	/**
	 * Answers <code>POST /api/release/administrator</code>: makes an
	 * administrator of the live application by one of its ways,
	 * <code>{"way":"password","answers":{"user.username":"owner","user.password":"..."}}</code>,
	 * or for a way signing in through the web window, the person signed in
	 * there, <code>{"way":"google"}</code>. What is typed is never written
	 * down, nor seen by the AI. Answers <code>204</code> once added, else its
	 * fixed reason: <code>not_valid</code>, with a <code>message</code> in plain
	 * words, <code>not_signed_in</code>, <code>no_such_way</code>,
	 * <code>not_deployed</code>, <code>not_connected</code> or
	 * <code>failed</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void addAdministrator(ServerHttpConnection connection) throws IOException {
		Path folder = Projects.get().activeFolder();
		if (folder == null) {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", Release.NOT_DEPLOYED));
			return;
		}
		String way = "";
		Map<String, String> answers = new java.util.LinkedHashMap<>();
		try {
			tools.jackson.databind.JsonNode body = mapper.readTree(connection.getRequest().getEntity().readAllBytes());
			way = body.path("way").asString("");
			body.path("answers").properties().forEach((entry) -> answers.put(entry.getKey(), entry.getValue().asString("")));
		} catch (JacksonException ex) {
			// Nothing given
		}
		Release.Live.Added added = Release.get().addAdministrator(folder, way, answers);
		if (Release.ADDED.equals(added.status())) {
			connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
		} else if (Release.NOT_VALID.equals(added.status())) {
			AiSessionLogic.writeJson(connection, 400, Map.of("reason", Release.NOT_VALID, "message",
					(added.message() == null) ? "That is not valid" : added.message()));
		} else {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", added.status()));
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

	/**
	 * Answers <code>POST /api/release/domain</code>: the person chose where the
	 * application is found, <code>{"choice":"buy","domain":"bloom-shop.com"}</code>,
	 * with <code>bring</code> for a domain they have, or <code>none</code> for
	 * AWS's own address, or <code>keep</code> for the address it has once live.
	 * Answers its <code>status</code>: <code>ready</code>
	 * with its <code>address</code>, <code>cloudfront</code>,
	 * <code>not_bought</code>, as the AWS window shows where to buy it, or
	 * <code>name_servers</code> with the <code>nameServers</code> to set where it
	 * was bought. Else its fixed reason: <code>not_valid</code>,
	 * <code>not_needed</code>, <code>not_connected</code> or
	 * <code>failed</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void chooseDomain(ServerHttpConnection connection) throws IOException {
		Path folder = Projects.get().activeFolder();
		if (folder == null) {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", Release.NOT_NEEDED));
			return;
		}
		String choice;
		String domain;
		try {
			tools.jackson.databind.JsonNode body = mapper.readTree(connection.getRequest().getEntity().readAllBytes());
			choice = body.path("choice").asString("");
			domain = body.path("domain").asString("");
		} catch (JacksonException ex) {
			AiSessionLogic.writeJson(connection, 400, Map.of("reason", Release.NOT_VALID));
			return;
		}
		Release.Live.Domain chosen = Release.get().chooseDomain(folder, choice, domain);
		switch (chosen.status()) {
		case Release.DOMAIN_READY, Release.DOMAIN_CLOUDFRONT, Release.DOMAIN_NOT_BOUGHT, Release.DOMAIN_NAME_SERVERS -> {
			Map<String, Object> answer = new java.util.LinkedHashMap<>();
			answer.put("status", chosen.status());
			if (chosen.domain() != null) {
				answer.put("domain", chosen.domain());
			}
			if (chosen.address() != null) {
				answer.put("address", chosen.address());
			}
			answer.put("nameServers", chosen.nameServers());
			AiSessionLogic.writeJson(connection, 200, answer);
		}
		case Release.NOT_VALID -> AiSessionLogic.writeJson(connection, 400, Map.of("reason", Release.NOT_VALID));
		default -> AiSessionLogic.writeJson(connection, 409, Map.of("reason", chosen.status()));
		}
	}

	/**
	 * Answers <code>POST /api/release/domain/ask</code>, <code>{"ask":true}</code>:
	 * the person asked to change where the live application is found, so its
	 * next release asks again, or with <code>false</code>, no longer. Answers
	 * <code>204</code>, or <code>409</code> with <code>not_deployed</code> as
	 * its reason when not live.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to keep it, or write the answer.
	 */
	public void askDomain(ServerHttpConnection connection) throws IOException {
		Path folder = Projects.get().activeFolder();
		boolean isAsked;
		try {
			isAsked = mapper.readTree(connection.getRequest().getEntity().readAllBytes()).path("ask").asBoolean(false);
		} catch (JacksonException ex) {
			AiSessionLogic.writeJson(connection, 400, Map.of("reason", Release.NOT_VALID));
			return;
		}
		if ((folder == null) || !Release.askDomain(folder, isAsked)) {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", Release.NOT_DEPLOYED));
			return;
		}
		connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
	}

	private static void reason(ServerHttpConnection connection, int status, Release.Status reason)
			throws IOException {
		AiSessionLogic.writeJson(connection, status, Map.of("reason", lower(reason)));
	}

	private static String lower(Release.Status status) {
		return status.name().toLowerCase(Locale.ROOT);
	}

}
