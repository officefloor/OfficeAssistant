package net.officefloor.assistant;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * <p>
 * Has the AI do a stage of the {@link Release}, in a session of its own with
 * the AI container, so a page closing or reloading never ends it.
 * <p>
 * The person is not asked while the change is released, so a question the AI
 * asks is answered for them, telling it to decide.
 * <p>
 * Advice the person asks for while going live is one conversation, kept until
 * going live ends, so the AI follows on. Turns are taken one at a time, so
 * advice waits for a turn of the release's under way, and the release's for
 * the advice.
 * <p>
 * An AI that says and does nothing for {@link #SILENCE}, while no tests run,
 * has its turn ended as {@link #SILENT}, so the release never waits on it
 * for ever, such as on a request to its provider that never answers. Tests
 * running count as working, as the AI can say nothing while its tool runs
 * them.
 *
 * @author Daniel Sagenschneider
 */
public class ReleaseAi implements Release.Ai {

	/**
	 * Answer to a question the AI asks during the release.
	 */
	static final String ANSWER = "Decide as you think best, as the person is not asked while the change is released.";

	/**
	 * Reason given when the AI container could not be reached, or the turn could
	 * not be followed.
	 */
	static final String FAILED = "failed";

	/**
	 * Reason given when the AI said and did nothing for {@link #silence}.
	 */
	public static final String SILENT = "silent";

	/**
	 * Longest the AI may say and do nothing, while no tests run, before its
	 * turn is ended. The AI is told of it, so it says what it is doing.
	 */
	static final Duration SILENCE = Duration.ofMinutes(5);

	/**
	 * Longest waited in silence, shortened for testing.
	 */
	static Duration silence = SILENCE;

	/**
	 * Longest to wait for the AI container to answer a request.
	 */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	/**
	 * Most times in a row the events may not be read before the turn is taken as
	 * failed, waiting a second between each.
	 */
	private static final int MAX_MISSED = 60;

	/**
	 * Format of an AI session identifier.
	 */
	private static final Pattern SESSION_ID = Pattern.compile("[a-f0-9]{32}");

	/**
	 * JSON mapper.
	 */
	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * Address of the AI container.
	 */
	private final String aiUrl;

	/**
	 * Identifier of the session of the turn under way, or <code>null</code>.
	 */
	private volatile String current = null;

	/**
	 * Takes the turns one at a time, in the order asked.
	 */
	private final ReentrantLock turns = new ReentrantLock(true);

	/**
	 * Identifier of the session of advice while going live, or
	 * <code>null</code>.
	 */
	private volatile String advice = null;

	/**
	 * Project of the session of advice.
	 */
	private String adviceProject = null;

	/**
	 * Identifier of the last event read in the session of advice, so the next
	 * turn reads only its own.
	 */
	private long adviceLast = 0;

	/**
	 * Indicates whether the application's tools are working, such as running
	 * its tests, so the AI is not silent while it waits on them.
	 */
	private final BooleanSupplier working;

	/**
	 * Instantiate, taking tests running, as OfficeBuild writes them, as the
	 * tools working.
	 *
	 * @param aiUrl Address of the AI container.
	 */
	public ReleaseAi(String aiUrl) {
		this(aiUrl, () -> "running".equals(TestsLogic.read(TestsLogic.FOLDER).state()));
	}

	/**
	 * Instantiate.
	 *
	 * @param aiUrl   Address of the AI container.
	 * @param working Indicates whether the application's tools are working.
	 */
	ReleaseAi(String aiUrl, BooleanSupplier working) {
		this.aiUrl = aiUrl;
		this.working = working;
	}

	@Override
	public Release.Turn turn(String project, String instruction) {
		return this.turn(project, instruction, new Release.Activity() {

			@Override
			public void tool(String name) {
				// Not followed
			}

			@Override
			public void said(String text) {
				// Not followed
			}
		});
	}

	@Override
	public Release.Turn turn(String project, String instruction, Release.Activity activity) {
		this.turns.lock();
		try {
			String id = this.start(project);
			if (id == null) {
				return new Release.Turn(FAILED, null);
			}
			try {
				return this.send(id, instruction, activity);
			} finally {
				this.end(id);
			}
		} finally {
			this.turns.unlock();
		}
	}

	@Override
	public Release.Turn advise(String project, String instruction, Release.Activity activity) {
		this.turns.lock();
		try {
			if ((this.advice != null) && !project.equals(this.adviceProject)) {
				this.endAdvice();
			}
			if (this.advice == null) {
				this.advice = this.start(project);
				this.adviceProject = project;
				this.adviceLast = 0;
				if (this.advice == null) {
					return new Release.Turn(FAILED, null);
				}
			}
			Release.Turn turn = this.send(this.advice, instruction, activity);
			if ((turn.reason() != null) && !"signed_out".equals(turn.reason())) {
				// Its session may be gone, so the next advice starts another
				this.endAdvice();
			}
			return turn;
		} finally {
			this.turns.unlock();
		}
	}

	@Override
	public void endAdvice() {
		String id = this.advice;
		this.advice = null;
		this.adviceProject = null;
		if (id != null) {
			this.end(id);
		}
	}

	/**
	 * Starts a session.
	 *
	 * @return Identifier of the session, or <code>null</code> if not started.
	 */
	private String start(String project) {
		try {
			HttpResponse<byte[]> started = AiClient.send(this.aiUrl, "POST", "/api/sessions",
					json(Map.of("application", project)), "application/json", TIMEOUT);
			String id = (started.statusCode() == 201) ? mapper.readTree(started.body()).path("id").asString("") : "";
			return SESSION_ID.matcher(id).matches() ? id : null;
		} catch (Exception ex) {
			return null;
		}
	}

	/**
	 * Sends the instruction in the session, following it until the turn ends.
	 */
	private Release.Turn send(String id, String instruction, Release.Activity activity) {
		this.current = id;
		try {
			HttpResponse<byte[]> sent = AiClient.send(this.aiUrl, "POST", "/api/sessions/" + id + "/messages",
					json(Map.of("text", instruction)), "application/json", TIMEOUT);
			if (sent.statusCode() == 409) {
				return new Release.Turn("signed_out", null);
			} else if (sent.statusCode() != 202) {
				return new Release.Turn(FAILED, null);
			}
			return this.follow(id, activity);
		} catch (Exception ex) {
			return new Release.Turn(FAILED, null);
		} finally {
			this.current = null;
		}
	}

	/**
	 * Ends a session.
	 */
	private void end(String id) {
		try {
			AiClient.send(this.aiUrl, "DELETE", "/api/sessions/" + id, null, null, TIMEOUT);
		} catch (Exception ex) {
			// Ended once the AI container next ends sessions
		}
	}

	/**
	 * Ends the turn under way by ending its session, so its events end.
	 */
	@Override
	public void cancel() {
		String id = this.current;
		if (id != null) {
			try {
				AiClient.send(this.aiUrl, "DELETE", "/api/sessions/" + id, null, null, TIMEOUT);
			} catch (Exception ex) {
				// Ended once the AI container next ends sessions
			}
		}
	}

	/**
	 * Follows the session's events until the turn ends.
	 */
	private Release.Turn follow(String id, Release.Activity activity) throws InterruptedException {
		Events events = new Events(id, activity);
		boolean isAdvice = id.equals(this.advice);
		if (isAdvice) {
			events.last = this.adviceLast;
		}
		AtomicBoolean silent = new AtomicBoolean(false);
		AtomicReference<InputStream> reading = new AtomicReference<>();
		Thread watching = new Thread(() -> this.watch(id, events, silent, reading), "Watching the AI's turn");
		watching.setDaemon(true);
		watching.start();
		try {
			Release.Turn turn = this.follow(id, events, silent, reading);
			return silent.get() ? new Release.Turn(SILENT, events.said) : turn;
		} finally {
			watching.interrupt();
			if (isAdvice) {
				this.adviceLast = events.last;
			}
		}
	}

	/**
	 * Follows the session's events until the turn ends.
	 */
	private Release.Turn follow(String id, Events events, AtomicBoolean silent,
			AtomicReference<InputStream> reading) throws InterruptedException {
		int missed = 0;
		while ((missed < MAX_MISSED) && !silent.get()) {
			try {
				HttpResponse<InputStream> answer = AiClient.open(this.aiUrl, "/api/sessions/" + id + "/events",
						events.last);
				if (answer.statusCode() == 404) {
					return new Release.Turn(FAILED, events.said);
				} else if (answer.statusCode() == 200) {
					missed = 0;
					try (InputStream input = answer.body()) {
						reading.set(input);
						Release.Turn ended = events.read(input);
						if (ended != null) {
							return ended;
						}
					} finally {
						reading.set(null);
					}
				} else {
					missed++;
				}
			} catch (InterruptedException ex) {
				throw ex;
			} catch (Exception ex) {
				missed++;
			}
			if (!silent.get()) {
				Thread.sleep(1000);
			}
		}
		return new Release.Turn(FAILED, events.said);
	}

	/**
	 * Ends the turn once the AI has said and done nothing for
	 * {@link #silence}, while the tools are not working, by ending its session
	 * and the events being read.
	 */
	private void watch(String id, Events events, AtomicBoolean silent, AtomicReference<InputStream> reading) {
		try {
			while (true) {
				if (this.working.getAsBoolean()) {
					events.heard = System.nanoTime();
				}
				long quiet = System.nanoTime() - events.heard;
				if (quiet >= silence.toNanos()) {
					silent.set(true);
					try {
						AiClient.send(this.aiUrl, "DELETE", "/api/sessions/" + id, null, null, TIMEOUT);
					} catch (Exception ex) {
						// The events being read are closed anyway
					}
					InputStream input = reading.get();
					if (input != null) {
						try {
							input.close();
						} catch (Exception ex) {
							// Ends as it can
						}
					}
					return;
				}
				Thread.sleep(Math.max(1, Math.min(1000, (silence.toNanos() - quiet) / 1_000_000)));
			}
		} catch (InterruptedException ex) {
			// The turn ended
		}
	}

	private static byte[] json(Object value) {
		return mapper.writeValueAsString(value).getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * Reads the session's events.
	 */
	private class Events {

		/**
		 * Identifier of the session.
		 */
		private final String id;

		/**
		 * Identifier of the last event read.
		 */
		private long last = 0;

		/**
		 * What the AI last said.
		 */
		private String said = null;

		/**
		 * When the AI was last heard from, as {@link System#nanoTime()}: an
		 * event, never a keep alive.
		 */
		private volatile long heard = System.nanoTime();

		/**
		 * Told what the AI does along the way.
		 */
		private final Release.Activity activity;

		private Events(String id, Release.Activity activity) {
			this.id = id;
			this.activity = activity;
		}

		/**
		 * Reads the events, until the stream ends or the turn does.
		 *
		 * @return {@link Release.Turn} once ended, or <code>null</code> if the
		 *         stream ended first.
		 */
		private Release.Turn read(InputStream input) throws Exception {
			BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
			long eventId = -1;
			String name = null;
			StringBuilder data = new StringBuilder();
			String line;
			while ((line = reader.readLine()) != null) {
				if (line.isEmpty()) {
					if (eventId >= 0) {
						this.last = eventId;
					}
					if (name != null) {
						this.heard = System.nanoTime();
					}
					Release.Turn ended = (name == null) ? null : this.handle(name, data.toString());
					if (ended != null) {
						return ended;
					}
					eventId = -1;
					name = null;
					data.setLength(0);
				} else if (!line.startsWith(":")) {
					int colon = line.indexOf(':');
					String field = (colon < 0) ? line : line.substring(0, colon);
					String value = (colon < 0) ? "" : line.substring(colon + 1);
					if (value.startsWith(" ")) {
						value = value.substring(1);
					}
					switch (field) {
					case "id":
						try {
							eventId = Long.parseLong(value);
						} catch (NumberFormatException ex) {
							// Keep the previous identifier
						}
						break;
					case "event":
						name = value;
						break;
					case "data":
						if (data.length() > 0) {
							data.append('\n');
						}
						data.append(value);
						break;
					default:
						break;
					}
				}
			}
			return null;
		}

		/**
		 * Handles an event.
		 *
		 * @return {@link Release.Turn} once the turn ends, else <code>null</code>.
		 */
		private Release.Turn handle(String name, String data) throws Exception {
			JsonNode json;
			try {
				json = mapper.readTree(data);
			} catch (RuntimeException ex) {
				return null; // ignore an event that can not be read
			}
			switch (name) {
			case "message":
				if (json.path("text").isString()) {
					this.said = json.path("text").stringValue();
					this.activity.said(this.said);
				}
				return null;
			case "tool":
				if (json.path("name").isString()) {
					this.activity.tool(json.path("name").stringValue());
				}
				return null;
			case "question":
				AiClient.send(ReleaseAi.this.aiUrl, "POST", "/api/sessions/" + this.id + "/answers",
						json(Map.of("id", json.path("id").asString(""), "answer", ANSWER)), "application/json",
						TIMEOUT);
				return null;
			case "done":
				String done = json.path("text").isString() ? json.path("text").stringValue() : null;
				return new Release.Turn(null, (this.said != null) ? this.said : done);
			case "error":
				String reason = json.path("reason").isString() ? json.path("reason").stringValue() : FAILED;
				return new Release.Turn(reason, this.said);
			default:
				return null;
			}
		}
	}

}
