package net.officefloor.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * <p>
 * The application's window: a {@link DisplayWindow} trusting only the
 * application's own certificate, opened over OfficeAssistant's page, as the
 * person mostly listens to the assistant then.
 * <p>
 * It offers the project's seed users as the person signs in, with the
 * {@link SignInList}.
 *
 * @author Daniel Sagenschneider
 */
public class ApplicationWindow extends DisplayWindow implements Application.Window {

	/**
	 * Class of the window, by which it is found on the display.
	 */
	static final String WINDOW_CLASS = "OfficeAssistantApplication";

	/**
	 * Port the window's browser listens on for remote debugging, on
	 * <code>127.0.0.1</code> inside the container only, never published.
	 * Playwright's MCP server attaches to it, so the AI sees and works the window.
	 */
	static final int DEBUGGING_PORT = 9222;

	/**
	 * Remote debugging address of the window's browser, given to OfficeBuild's
	 * MCP server.
	 */
	static final String DEBUGGING_ADDRESS = "http://127.0.0.1:" + DEBUGGING_PORT;

	/**
	 * Finds the application's window in what <code>xwininfo -root -tree</code>
	 * lists.
	 *
	 * @param tree What is listed.
	 * @return {@link Geometry}, or <code>null</code> if not shown.
	 */
	static Geometry find(String tree) {
		return find(tree, WINDOW_CLASS);
	}

	/**
	 * Obtains the hash of a certificate's public key, by which Chromium trusts
	 * it alone.
	 *
	 * @param certificate Certificate, in PEM.
	 * @return Base 64 of the SHA 256 of its public key.
	 * @throws Exception If fails to read it.
	 */
	static String publicKeyHash(Path certificate) throws Exception {
		try (InputStream input = Files.newInputStream(certificate)) {
			byte[] key = CertificateFactory.getInstance("X.509").generateCertificate(input).getPublicKey()
					.getEncoded();
			return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(key));
		}
	}

	/**
	 * Obtains the folder of the project worked on, or <code>null</code>, for its
	 * seed users.
	 */
	private final Supplier<Path> project;

	/**
	 * Folder of the {@link SignInList} the window loads, or <code>null</code>
	 * when there is none, such as for a notice.
	 */
	private Path signInList = null;

	/**
	 * Instantiate, with the profile in the person's settings.
	 */
	public ApplicationWindow() {
		this(Path.of(System.getProperty("user.home"), ".config", "officeassistant", "application"),
				() -> Projects.get().activeFolder());
	}

	/**
	 * Instantiate, with no project.
	 *
	 * @param profile Folder of the window's own profile.
	 */
	ApplicationWindow(Path profile) {
		this(profile, () -> null);
	}

	/**
	 * Instantiate.
	 *
	 * @param profile Folder of the window's own profile.
	 * @param project Obtains the folder of the project worked on, or
	 *                <code>null</code>, for its seed users.
	 */
	ApplicationWindow(Path profile, Supplier<Path> project) {
		super(profile, WINDOW_CLASS, DEBUGGING_PORT, "The application's window");
		this.project = project;
	}

	/**
	 * Obtains the command opening the window.
	 *
	 * @param address Address of the application.
	 * @param trusted Hash of the public key trusted, or <code>null</code>.
	 * @param at      Where to open it, in the display's pixels, or
	 *                <code>null</code> for the first time.
	 * @param screen  Person's main screen, or <code>null</code> if not known.
	 * @param display Display's size, or <code>null</code> if not known.
	 * @return Command.
	 */
	List<String> command(String address, String trusted, Geometry at, Screen screen, Geometry display) {
		return this.command(this.options(trusted), "--app=" + address, at, screen, display);
	}

	/**
	 * Obtains the options of the window.
	 *
	 * @param trusted Hash of the public key trusted, or <code>null</code>.
	 * @return Options.
	 */
	private List<String> options(String trusted) {
		List<String> options = new ArrayList<>();
		if (trusted != null) {
			options.add("--ignore-certificate-errors-spki-list=" + trusted);
		}
		if (this.signInList != null) {
			// Only the list of seed users, never another extension
			options.add("--load-extension=" + this.signInList);
			options.add("--disable-extensions-except=" + this.signInList);
		}
		return options;
	}

	/**
	 * Turns off what Chromium itself remembers of forms: what was typed, and
	 * passwords. Its own list would open over the {@link SignInList}, which is
	 * the only one the person needs. All else in the profile is kept.
	 */
	@Override
	protected void prepareProfile() throws IOException {
		Path file = this.profile.resolve("Default").resolve("Preferences");
		ObjectMapper mapper = new ObjectMapper();
		ObjectNode preferences = mapper.createObjectNode();
		if (Files.isRegularFile(file)) {
			try {
				if (mapper.readTree(Files.readAllBytes(file)) instanceof ObjectNode existing) {
					preferences = existing;
				}
			} catch (JacksonException ex) {
				// Chromium could not read it either, so starts afresh
			}
		}
		preferences.put("credentials_enable_service", false);
		preferences.put("credentials_enable_autosignin", false);
		child(preferences, "autofill").put("profile_enabled", false).put("credit_card_enabled", false);
		child(preferences, "profile").put("password_manager_leak_detection", false);
		Files.createDirectories(file.getParent());
		Files.write(file, mapper.writeValueAsBytes(preferences));
	}

	/**
	 * Obtains a group of the preferences, added if not there.
	 *
	 * @param preferences Preferences.
	 * @param name        Name of the group.
	 * @return Group.
	 */
	private static ObjectNode child(ObjectNode preferences, String name) {
		return (preferences.get(name) instanceof ObjectNode group) ? group : preferences.putObject(name);
	}

	/**
	 * Obtains the page of a notice.
	 *
	 * @param notice {@link Application.Notice}.
	 * @return HTML of the page.
	 */
	static String noticePage(Application.Notice notice) {
		String title, text;
		switch (notice) {
		case FAILED:
			title = "Your application has a problem";
			text = "Your application has technical issues, so it can not be shown. Please ask Office Assistant to fix it.";
			break;
		default:
			title = "Your application will be shown here";
			text = "Once your application is built, it will be shown in a window like this.";
			break;
		}
		return """
				<!doctype html>
				<html lang="en">
				<head>
				<meta charset="UTF-8">
				<title>%s</title>
				<style>
				:root { color-scheme: light dark; font-family: system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif; line-height: 1.5; }
				body { margin: 0; min-height: 100vh; display: grid; place-items: center; background: #f7f7f5; color: #1d1d1b; }
				main { text-align: center; padding: 2rem; max-width: 36rem; }
				h1 { font-size: 1.5rem; margin: 0 0 0.75rem; }
				p { margin: 0; color: #5f5f5a; font-size: 1.1rem; }
				@media (prefers-color-scheme: dark) { body { background: #161615; color: #ededea; } p { color: #a3a39c; } }
				</style>
				</head>
				<body><main><h1>%s</h1><p>%s</p></main></body>
				</html>
				""".formatted(title, title, text);
	}

	@Override
	public synchronized void notice(Application.Notice notice) {
		Path page = this.profile.resolveSibling("notice-" + notice.name().toLowerCase(Locale.ROOT) + ".html");
		try {
			Files.createDirectories(page.getParent());
			Files.writeString(page, noticePage(notice), StandardCharsets.UTF_8);
		} catch (IOException ex) {
			System.err.println("The application's window could not show its notice");
			return;
		}
		this.signInList = null;
		this.show(this.options(null), "--app=" + page.toUri().toString());
	}

	@Override
	public boolean isShowing(String address) {
		if (!this.isOpen()) {
			return false;
		}
		try {
			java.net.HttpURLConnection connection = (java.net.HttpURLConnection) java.net.URI
					.create(DEBUGGING_ADDRESS + "/json/list").toURL().openConnection();
			connection.setConnectTimeout(1000);
			connection.setReadTimeout(1000);
			try (InputStream answer = connection.getInputStream()) {
				for (JsonNode page : new ObjectMapper()
						.readTree(answer.readAllBytes())) {
					String url = page.path("url").asString("");
					String title = page.path("title").asString("");
					// Loaded once it has its own title, not its address
					if ("page".equals(page.path("type").asString("")) && url.startsWith(address) && !title.isBlank()
							&& !url.contains(title)) {
						return true;
					}
				}
			} finally {
				connection.disconnect();
			}
		} catch (IOException | RuntimeException ex) {
			// Not yet listening
		}
		return false;
	}

	/**
	 * Writes out the {@link SignInList} of the project's seed users, which the
	 * window then loads, offering them as the person signs in.
	 *
	 * @param address Address of the application.
	 */
	synchronized void offerSeedUsers(String address) {
		Path list = this.profile.resolveSibling("signin-list");
		try {
			Path project;
			try {
				project = this.project.get();
			} catch (RuntimeException ex) {
				project = null;
			}
			this.signInList = SignInList.write(list, address, SignInList.read(project));
		} catch (IOException ex) {
			this.signInList = null;
			System.err.println("The application's seed users could not be offered in its window");
		}
	}

	@Override
	public synchronized void open(String address, Path certificate) {
		this.offerSeedUsers(address);
		String trusted = null;
		if (certificate != null) {
			try {
				trusted = publicKeyHash(certificate);
			} catch (Exception ex) {
				System.err.println("The application's certificate could not be read");
			}
		}
		this.show(this.options(trusted), "--app=" + address);
	}

}
