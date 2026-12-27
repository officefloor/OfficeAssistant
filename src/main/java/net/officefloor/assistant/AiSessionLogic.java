package net.officefloor.assistant;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps a session with the AI container, and gives its events to the web
 * interface.
 * <p>
 * The AI container sends server sent events. This class reads them on a thread
 * of its own and keeps the recent ones, so the browser can ask for them in
 * plain JSON. The browser therefore needs no event stream of its own.
 *
 * @author Daniel Sagenschneider
 */
public class AiSessionLogic {

	/**
	 * Longest to wait for the AI container to answer a request.
	 */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	/**
	 * Longest prompt accepted.
	 */
	private static final int MAX_PROMPT = 64 * 1024;

	/**
	 * Most events kept for the browser.
	 */
	private static final int MAX_EVENTS = 1000;

	/**
	 * OfficeBuild's tools that build the application.
	 */
	static final Set<String> BUILDING_TOOLS = Set.of("build", "check", "run");

	/**
	 * Format of an AI session identifier.
	 */
	private static final Pattern SESSION_ID = Pattern.compile("[a-f0-9]{32}");

	/**
	 * JSON mapper.
	 */
	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * Sessions by identifier.
	 */
	private static final Map<String, AiSession> sessions = new ConcurrentHashMap<>();

	/**
	 * How long a session may go unread before it is ended. The page reads its
	 * session every second, and at least once a minute while hidden. So a session
	 * unread this long belongs to a page that went without saying so, such as a
	 * browser that stopped. Each session holds the AI's program, so is not kept.
	 */
	static final Duration UNREAD = Duration.ofMinutes(10);

	/**
	 * Keeps a session.
	 *
	 * @param session {@link AiSession}.
	 */
	static void keep(AiSession session) {
		sessions.put(session.id, session);
	}

	/**
	 * Whether a session is kept.
	 *
	 * @param id Identifier of the session.
	 * @return Whether kept.
	 */
	static boolean isKept(String id) {
		return sessions.containsKey(id);
	}

	/**
	 * Ends the sessions that have gone unread too long.
	 *
	 * @param now Time now.
	 */
	static void endUnread(Instant now) {
		for (AiSession session : sessions.values()) {
			if (session.isUnread(now)) {
				end(session.id, session.aiUrl);
			}
		}
	}

	/**
	 * Ends a session, here and in the AI container. The AI container is told in
	 * the background, so the page never waits on it.
	 *
	 * @param id    Identifier of the session.
	 * @param aiUrl Address of the AI container, for a session not kept here, such
	 *              as one started before OfficeAssistant restarted.
	 */
	private static void end(String id, String aiUrl) {
		AiSession session = sessions.remove(id);
		if (session != null) {
			session.close();
		}
		String url = (session != null) ? session.aiUrl : aiUrl;
		Thread ending = new Thread(() -> {
			try {
				AiClient.send(url, "DELETE", "/api/sessions/" + id, null, null, TIMEOUT);
			} catch (Exception ex) {
				// Ending the session locally is enough
			}
		}, "ai-session-end-" + id);
		ending.setDaemon(true);
		ending.start();
	}

	/**
	 * Answers <code>POST /api/ai/sessions</code>: starts a session with the AI.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void createSession(ServerHttpConnection connection) throws IOException {
		endUnread(Instant.now());

		// The project worked on, once ready
		String application = Projects.get().getActive();
		if (application == null) {
			error(connection, 409, "Your application is still being set up.");
			return;
		}
		try {
			byte[] request = mapper.writeValueAsString(Map.of("application", application))
					.getBytes(StandardCharsets.UTF_8);
			HttpResponse<byte[]> answer = AiClient.send(AiClient.getAiUrl(), "POST", "/api/sessions", request,
					"application/json", TIMEOUT);
			if (answer.statusCode() == 201) {
				JsonNode json = mapper.readTree(answer.body());
				String id = json.path("id").asString();
				if ((id == null) || !SESSION_ID.matcher(id).matches()) {
					unavailable(connection);
					return;
				}
				sessions.computeIfAbsent(id, AiSession::new).start();
				write(connection, 201, answer.body());
			} else {
				// The AI's status alone says why, so nothing of its answer is passed on
				writeStatus(connection, answer.statusCode());
			}
		} catch (Exception ex) {
			unavailable(connection);
		}
	}

	/**
	 * Indicates whether the change's requirements are taken with nothing yet
	 * built from them.
	 */
	/**
	 * Obtains the prompt joining {@link Git#MAIN} with the change being
	 * prototyped, when it moved on in a way that could not be joined by itself.
	 *
	 * @return Prompt, or <code>null</code> when nothing is to be joined.
	 */
	private static String joining() {
		try {
			Change.View change = Projects.get().view().change();
			Path folder = Projects.get().activeFolder();
			return ((change != null) && change.joining() && (folder != null)) ? Change.joiningPrompt(folder) : null;
		} catch (RuntimeException ex) {
			return null;
		}
	}

	/**
	 * Indicates whether the AI is working on a turn in any conversation, so
	 * nothing changes the project under it.
	 *
	 * @return <code>true</code> if a turn is under way.
	 */
	public static boolean isAnyTurnRunning() {
		return sessions.values().stream().anyMatch(AiSession::isTurning);
	}

	private static boolean isBuilding() {
		try {
			Change.View change = Projects.get().view().change();
			return (change != null) && change.building();
		} catch (RuntimeException ex) {
			return false;
		}
	}

	/**
	 * Answers <code>POST /api/ai/messages</code>: sends a prompt to the AI, or,
	 * with <code>opening</code>, opens the conversation for the person, so the
	 * AI asks its first question, or, with <code>examples</code>, the names of
	 * files the person just gave, asks the AI to look at them, with
	 * {@link ExampleFiles#prompt(List)}. Each is a prompt of the change, kept as
	 * any other.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void sendMessage(ServerHttpConnection connection) throws IOException {
		JsonNode body = readBody(connection);
		String id = text(body, "session");
		boolean opening = (body != null) && body.path("opening").isBoolean() && body.path("opening").booleanValue();
		// Opened once the requirements are taken, the AI builds them, or joins
		// main, which moved on, with the change
		String joining = opening ? joining() : null;
		boolean building = opening && ((joining != null) || isBuilding());
		String prompt = (joining != null) ? joining
				: building ? Change.BUILDING : opening ? Change.OPENING : text(body, "text");
		AiSession session = session(connection, id);
		if (session == null) {
			return;
		}
		if (building && (joining == null)) {
			// Files given with the change's first request, now there is somewhere
			// to keep their summaries
			ExampleFiles examples = ExampleFiles.get();
			List<String> given = examples.unsummarised(examples.project().folder());
			if (!given.isEmpty()) {
				prompt += " " + ExampleFiles.look(given);
			}
		}
		if (!opening && (body != null) && body.path("examples").isArray()) {
			// Files the person just gave, so OfficeAssistant asks the AI to look
			prompt = examplesPrompt(body.path("examples"));
			if (prompt == null) {
				error(connection, 404, "Those files are not given. Give them again.");
				return;
			}
		}
		if ((prompt == null) || (prompt.length() > MAX_PROMPT)) {
			error(connection, 400, "There is nothing to send.");
			return;
		}

		if (opening && !building) {
			session.opened();
		} else {
			// What the person tries keeps running, so the AI sees and works its
			// window, until the AI first builds it
			session.prompted(prompt, Instant.now());
			if (!opening) {
				WebMcp.get().personSaid();
			}
		}
		try {
			byte[] request = mapper.writeValueAsString(Map.of("text", prompt)).getBytes(StandardCharsets.UTF_8);
			HttpResponse<byte[]> answer = AiClient.send(AiClient.getAiUrl(), "POST",
					"/api/sessions/" + id + "/messages", request, "application/json", TIMEOUT);
			if (answer.statusCode() != 202) {
				session.prompted(null, null); // never started
			}
			writeStatus(connection, answer.statusCode());
		} catch (Exception ex) {
			session.prompted(null, null);
			unavailable(connection);
		}
	}

	/**
	 * Obtains the prompt asking the AI to look at the files the person gave.
	 *
	 * @param names Names of the files, as the page gave them.
	 * @return Prompt, or <code>null</code> when a file is not given, or no change
	 *         is being prototyped.
	 */
	static String examplesPrompt(JsonNode names) {
		ExampleFiles examples = ExampleFiles.get();
		Path folder = examples.project().folder();
		if ((folder == null) || (examples.project().prototyping() == null) || names.isEmpty()) {
			return null;
		}
		List<String> given = new ArrayList<>();
		for (JsonNode name : names) {
			ExampleFiles.File file = name.isString() ? examples.find(folder, name.stringValue()) : null;
			if (file == null) {
				return null;
			}
			if (!given.contains(file.name())) {
				given.add(file.name());
			}
		}
		return ExampleFiles.prompt(given);
	}

	/**
	 * Answers <code>GET /api/ai/events</code>: the events since the browser last
	 * asked.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getEvents(ServerHttpConnection connection) throws IOException {
		String id = query(connection, "session");
		AiSession session = session(connection, id);
		if (session == null) {
			return;
		}
		long after = longValue(query(connection, "after"), 0);
		writeJson(connection, 200, session.poll(after));
		endUnread(Instant.now());
	}

	/**
	 * Answers <code>POST /api/ai/answers</code>: answers a question from the AI.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void answer(ServerHttpConnection connection) throws IOException {
		JsonNode body = readBody(connection);
		String id = text(body, "session");
		String question = text(body, "id");
		String answer = text(body, "answer");
		if (session(connection, id) == null) {
			return;
		}
		if ((question == null) || (answer == null)) {
			error(connection, 400, "An answer is needed.");
			return;
		}
		WebMcp.get().personSaid();
		try {
			byte[] request = mapper.writeValueAsString(Map.of("id", question, "answer", answer))
					.getBytes(StandardCharsets.UTF_8);
			HttpResponse<byte[]> response = AiClient.send(AiClient.getAiUrl(), "POST",
					"/api/sessions/" + id + "/answers", request, "application/json", TIMEOUT);
			writeStatus(connection, response.statusCode());
		} catch (Exception ex) {
			unavailable(connection);
		}
	}

	/**
	 * Answers <code>DELETE /api/ai/sessions</code>: ends the session.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void deleteSession(ServerHttpConnection connection) throws IOException {
		String id = query(connection, "session");
		if ((id != null) && SESSION_ID.matcher(id).matches()) {
			end(id, AiClient.getAiUrl());
		}
		connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
	}

	private static AiSession session(ServerHttpConnection connection, String id) throws IOException {
		if ((id == null) || !SESSION_ID.matcher(id).matches()) {
			error(connection, 404, "There is no such session.");
			return null;
		}
		AiSession session = sessions.get(id);
		if (session == null) {
			error(connection, 404, "There is no such session.");
		}
		return session;
	}

	private static JsonNode readBody(ServerHttpConnection connection) throws IOException {
		byte[] body = connection.getRequest().getEntity().readAllBytes();
		if (body.length > MAX_PROMPT) {
			return null;
		}
		try {
			return mapper.readTree(body);
		} catch (Exception ex) {
			return null;
		}
	}

	private static String text(JsonNode node, String name) {
		if (node == null) {
			return null;
		}
		JsonNode value = node.get(name);
		if ((value == null) || !value.isString()) {
			return null;
		}
		String text = value.stringValue();
		return ((text == null) || text.isBlank()) ? null : text;
	}

	static String query(ServerHttpConnection connection, String name) {
		String uri = connection.getRequest().getUri();
		int start = uri.indexOf('?');
		if (start < 0) {
			return null;
		}
		for (String pair : uri.substring(start + 1).split("&")) {
			int equals = pair.indexOf('=');
			String key = (equals < 0) ? pair : pair.substring(0, equals);
			if (name.equals(key)) {
				return URLDecoder.decode((equals < 0) ? "" : pair.substring(equals + 1), StandardCharsets.UTF_8);
			}
		}
		return null;
	}

	private static long longValue(String value, long defaultValue) {
		try {
			return (value == null) ? defaultValue : Long.parseLong(value);
		} catch (NumberFormatException ex) {
			return defaultValue;
		}
	}

	private static void unavailable(ServerHttpConnection connection) throws IOException {
		error(connection, 503, "Office Assistant is not ready. It may still be starting.");
	}

	static void error(ServerHttpConnection connection, int status, String message) throws IOException {
		writeJson(connection, status, Map.of("message", message));
	}

	private static void writeStatus(ServerHttpConnection connection, int status) throws IOException {
		connection.getResponse().setStatus(HttpStatus.getHttpStatus(status));
	}

	private static void write(ServerHttpConnection connection, int status, byte[] body) throws IOException {
		connection.getResponse().setStatus(HttpStatus.getHttpStatus(status));
		if ((body != null) && (body.length > 0)) {
			connection.getResponse().setContentType("application/json", StandardCharsets.UTF_8);
			connection.getResponse().getEntity().write(body);
		}
	}

	static void writeJson(ServerHttpConnection connection, int status, Object value) throws IOException {
		write(connection, status, mapper.writeValueAsString(value).getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * A session with the AI container, reading its events.
	 */
	static class AiSession {

		/**
		 * Identifier of the session.
		 */
		private final String id;

		/**
		 * Address of the AI container.
		 */
		private final String aiUrl;

		/**
		 * Events kept for the browser.
		 */
		private final List<AiEvent> events = new ArrayList<>();

		/**
		 * Identifier of the last event read.
		 */
		private volatile long lastId = 0;

		/**
		 * Whether the session has ended.
		 */
		private volatile boolean closed = false;

		/**
		 * When the page last read the session.
		 */
		private volatile Instant read = Instant.now();

		/**
		 * Whether the AI container lost the session.
		 */
		private volatile boolean lost = false;

		/**
		 * Stream reading the AI container's events, or <code>null</code>.
		 */
		private volatile InputStream stream = null;

		/**
		 * Thread reading the events.
		 */
		private Thread thread = null;

		/**
		 * Prompt of the turn under way, or <code>null</code>.
		 */
		private String prompt = null;

		/**
		 * When the prompt was given.
		 */
		private Instant given = null;

		/**
		 * What the AI said in the turn, as the page shows it.
		 */
		private final StringBuilder response = new StringBuilder();

		/**
		 * Whether the turn under way opens the conversation for the person.
		 */
		private boolean opening = false;

		/**
		 * Starts a turn with a prompt, or ends it.
		 *
		 * @param prompt Prompt, or <code>null</code> when the turn never started.
		 * @param given  When it was given.
		 */
		synchronized void prompted(String prompt, Instant given) {
			this.prompt = prompt;
			this.given = given;
			this.opening = false;
			this.response.setLength(0);
		}

		/**
		 * Indicates whether a turn is under way.
		 *
		 * @return <code>true</code> while the AI works on a prompt, or opens the
		 *         conversation.
		 */
		synchronized boolean isTurning() {
			return (this.prompt != null) || this.opening;
		}

		/**
		 * Starts the turn opening the conversation for the person. It is not
		 * the person's prompt, so is never kept, and changes nothing to try.
		 */
		synchronized void opened() {
			this.prompted(null, null);
			this.opening = true;
		}

		/**
		 * Indicates whether the turn under way opens the conversation.
		 *
		 * @return <code>true</code> while the conversation is being opened.
		 */
		synchronized boolean isOpening() {
			return this.opening;
		}

		/**
		 * Obtains the turn's prompt once it is done, ending the turn.
		 *
		 * @param done Text of the <code>done</code> event, shown when the AI said
		 *             nothing else, or <code>null</code> when the turn failed.
		 * @return {@link Change.Prompt}, or <code>null</code> when there is none,
		 *         or the turn failed, so the person sends it again.
		 */
		synchronized Change.Prompt turnEnded(String done) {
			Change.Prompt ended = null;
			if ((this.prompt != null) && (done != null)) {
				String said = (this.response.length() > 0) ? this.response.toString() : done;
				ended = new Change.Prompt(this.given, this.prompt, said);
			}
			this.prompted(null, null);
			return ended;
		}

		/**
		 * Adds what the AI said.
		 */
		synchronized void said(String text) {
			if (this.response.length() > 0) {
				this.response.append("\n\n");
			}
			this.response.append(text);
		}

		AiSession(String id) {
			this(id, AiClient.getAiUrl());
		}

		AiSession(String id, String aiUrl) {
			this.id = id;
			this.aiUrl = aiUrl;
		}

		/**
		 * Starts reading the events.
		 */
		synchronized void start() {
			if (this.thread != null) {
				return;
			}
			this.thread = new Thread(this::consume, "ai-session-" + this.id);
			this.thread.setDaemon(true);
			this.thread.start();
		}

		/**
		 * Obtains the events after the one the browser has read.
		 *
		 * @param after Identifier of the last event the browser read.
		 * @return {@link AiEvents}.
		 */
		synchronized AiEvents poll(long after) {
			this.readAt(Instant.now());
			List<AiEvent> found = new ArrayList<>();
			for (AiEvent event : this.events) {
				if (event.id > after) {
					found.add(event);
				}
			}
			return new AiEvents(found, this.lastId, this.closed, this.lost);
		}

		/**
		 * Notes when the page read the session.
		 *
		 * @param at When read.
		 */
		void readAt(Instant at) {
			this.read = at;
		}

		/**
		 * Whether the page has not read the session for too long.
		 *
		 * @param now Time now.
		 * @return Whether unread too long.
		 */
		boolean isUnread(Instant now) {
			return this.read.plus(UNREAD).isBefore(now);
		}

		/**
		 * Ends reading the events.
		 */
		void close() {
			this.closed = true;
			InputStream current = this.stream;
			if (current != null) {
				try {
					current.close();
				} catch (IOException ex) {
					// Closing
				}
			}
			Thread currentThread = this.thread;
			if (currentThread != null) {
				currentThread.interrupt();
			}
		}

		private synchronized void add(AiEvent event) {
			if (event.id <= this.lastId) {
				return;
			}
			this.lastId = event.id;
			this.events.add(event);
			if (this.events.size() > MAX_EVENTS) {
				this.events.remove(0);
			}
		}

		private void consume() {
			while (!this.closed) {
				try {
					HttpResponse<InputStream> answer = AiClient.open(this.aiUrl,
							"/api/sessions/" + this.id + "/events", this.lastId);
					if (answer.statusCode() != 200) {
						if (answer.statusCode() == 404) {
							this.lost = true;
							return;
						}
						pause();
						continue;
					}
					try (InputStream input = answer.body()) {
						this.stream = input;
						read(input);
					} finally {
						this.stream = null;
					}
				} catch (InterruptedException ex) {
					return;
				} catch (Exception ex) {
					if (this.closed) {
						return;
					}
				}
				if (!this.closed) {
					try {
						Thread.sleep(1000);
					} catch (InterruptedException ex) {
						return;
					}
				}
			}
		}

		/**
		 * Keeps the prompt while prototyping, or takes the change's requirements
		 * once the AI has written them, then starts the application for the
		 * person to try.
		 *
		 * @param prompt {@link Change.Prompt} of the turn, or <code>null</code>.
		 */
		private static void turnDone(Change.Prompt prompt) {
			if (prompt != null) {
				try {
					// First, so a turn writing the requirements is never kept as a prompt
					String kept = Projects.get().keepPrompt(prompt);
					java.nio.file.Path folder = Projects.get().activeFolder();
					String project = Projects.get().getActive();
					if ((kept != null) && (folder != null) && (project != null)
							&& (Release.get().review(folder, project) == Release.Status.STARTED)) {
						// A fix in final review, checked first, which then starts the application
						return;
					}
				} catch (RuntimeException ex) {
					System.err.println("The prompt could not be kept");
				}
			}
			try {
				Projects.get().takeRequirements();
			} catch (RuntimeException ex) {
				// The requirements are taken after the next turn
				System.err.println("The requirements could not be taken");
			}
			try {
				Application.get().start(Projects.get().trying(), Projects.get().version());
			} catch (RuntimeException ex) {
				System.err.println("The application could not be started");
			}
		}

		/**
		 * Tells the application the AI started it itself.
		 */
		private static void runByAi() {
			try {
				java.nio.file.Path folder = Projects.get().runFolder();
				if (folder != null) {
					Application.get().runByAi(folder);
				} else {
					System.err.println("The application the AI ran is not shown, as its module is not known");
				}
			} catch (RuntimeException ex) {
				// Its window opens once the turn ends
				System.err.println("The application the AI ran is not shown: " + ex);
			}
		}

		/**
		 * Tells the application a build has started.
		 */
		private static void building() {
			try {
				Application.get().building();
			} catch (RuntimeException ex) {
				// The window's notice stays until the application starts
			}
		}

		private static void pause() throws InterruptedException {
			Thread.sleep(1000);
		}

		private void read(InputStream input) throws IOException {
			BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
			long id = -1;
			String name = null;
			StringBuilder data = new StringBuilder();
			String line;
			while (!this.closed && ((line = reader.readLine()) != null)) {
				if (line.isEmpty()) {
					if (name != null) {
						try {
							JsonNode json = mapper.readTree(data.toString());
							if (json != null) {
								if ("message".equals(name) && json.path("text").isString()) {
									said(json.path("text").stringValue());
								} else if ("tool".equals(name) && BUILDING_TOOLS.contains(json.path("name").asString(""))) {
									// A notice in the application's window closes as a build starts
									building();
									if ("run".equals(json.path("name").asString(""))) {
										// Its window opens once it answers, so the AI sees it
										runByAi();
									}
								} else if ("done".equals(name)) {
									// Before the page sees the turn end, so it then sees
									// the change move on once the requirements are written
									String text = json.path("text").isString() ? json.path("text").stringValue() : "";
									boolean opened = isOpening();
									Change.Prompt ended = turnEnded(text);
									if (!opened) {
										turnDone(ended);
									}
								} else if ("error".equals(name)) {
									turnEnded(null);
								}
								add(new AiEvent((id >= 0) ? id : this.lastId + 1, name, json));
							}
						} catch (Exception ex) {
							// Ignore an event that can not be read
						}
					}
					id = -1;
					name = null;
					data.setLength(0);
					continue;
				}
				if (line.startsWith(":")) {
					continue;
				}
				int colon = line.indexOf(':');
				String field = (colon < 0) ? line : line.substring(0, colon);
				String value = (colon < 0) ? "" : line.substring(colon + 1);
				if (value.startsWith(" ")) {
					value = value.substring(1);
				}
				switch (field) {
				case "id":
					try {
						id = Long.parseLong(value);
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
	}
}
