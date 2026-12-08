package net.officefloor.assistant;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

import net.officefloor.server.http.HttpStatus;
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
	 * Answers <code>POST /api/release</code>: starts releasing the change being
	 * prototyped, or carries on a paused release. Answers <code>202</code> once
	 * started, else a status and its fixed reason.
	 * <p>
	 * A large change is answered <code>large_change</code>, with its lines and
	 * the lines warned at, so the person is warned first. Then
	 * <code>?large=wanted</code> starts it.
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
		boolean isLargeWanted = LARGE_WANTED.equals(AiSessionLogic.query(connection, "large"));
		Release.Status status = Release.get().start(folder, project, isLargeWanted);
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
	 * Answers <code>POST /api/release/live</code>: the person says the release
	 * looks good, so it goes live.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void goLive(ServerHttpConnection connection) throws IOException {
		String project = Projects.get().getActive();
		Path folder = Projects.get().activeFolder();
		if ((project == null) || (folder == null)) {
			reason(connection, 409, Release.Status.NOT_RELEASING);
			return;
		}
		Release.Status status = Release.get().goLive(folder, project);
		switch (status) {
		case LIVE:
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

	private static void reason(ServerHttpConnection connection, int status, Release.Status reason)
			throws IOException {
		AiSessionLogic.writeJson(connection, status, Map.of("reason", lower(reason)));
	}

	private static String lower(Release.Status status) {
		return status.name().toLowerCase(Locale.ROOT);
	}

}
