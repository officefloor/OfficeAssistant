package net.officefloor.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * The list of the application's seed users, offered in its window as a
 * password manager does, so the person signs in again after each start with a
 * click rather than typing.
 * <p>
 * It is an extension, in this jar, loaded only by the application's window.
 * Each time the window opens, it is written out with the project's seed users,
 * read from <code>seed/users/&lt;pool&gt;.json</code>, in its own folder. So no
 * address offers them, and the application's own code can never read them.
 * They are development data, never a real person's password.
 *
 * @author Daniel Sagenschneider
 */
public class SignInList {

	/**
	 * Files of the extension, in this jar.
	 */
	private static final List<String> FILES = List.of("manifest.json", "signin.js");

	/**
	 * File the extension's seed users are written to.
	 */
	static final String USERS_FILE = "users.js";

	/**
	 * Most seed users offered, so a large seed never makes a long list.
	 */
	static final int MAX_USERS = 50;

	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * A seed user.
	 *
	 * @param username User name.
	 * @param password Password, development data only.
	 * @param groups   Groups it is in.
	 */
	public record User(String username, String password, List<String> groups) {

		@Override
		public String toString() {
			return "User[" + this.username + "]"; // never the password
		}
	}

	/**
	 * Reads the seed users of a project.
	 *
	 * @param project Folder of the project, or <code>null</code>.
	 * @return Seed users, in the order of their files and then as written.
	 */
	public static List<User> read(Path project) {
		List<User> users = new ArrayList<>();
		if (project == null) {
			return users;
		}
		Path folder = project.resolve("seed").resolve("users");
		if (!Files.isDirectory(folder)) {
			return users;
		}
		try (Stream<Path> files = Files.list(folder)) {
			for (Path file : files.filter((each) -> each.getFileName().toString().endsWith(".json")).sorted()
					.toList()) {
				JsonNode pool;
				try {
					pool = mapper.readTree(Files.readString(file));
				} catch (IOException | RuntimeException ex) {
					continue; // not seed users, so offered none from it
				}
				for (Map.Entry<String, JsonNode> entry : pool.properties()) {
					JsonNode password = entry.getValue().path("password");
					if (!password.isString() || entry.getKey().isBlank() || (users.size() >= MAX_USERS)) {
						continue;
					}
					List<String> groups = new ArrayList<>();
					for (JsonNode group : entry.getValue().path("groups")) {
						if (group.isString()) {
							groups.add(group.stringValue());
						}
					}
					users.add(new User(entry.getKey(), password.stringValue(), List.copyOf(groups)));
				}
			}
		} catch (IOException ex) {
			return users;
		}
		return users;
	}

	/**
	 * Writes the extension out, with the seed users, for the window to load.
	 *
	 * @param folder  Folder to write it in, emptied first.
	 * @param address Address of the application, the only one it acts on.
	 * @param users   Seed users.
	 * @return Folder of the extension, or <code>null</code> when there are no
	 *         seed users, so none is loaded.
	 * @throws IOException If fails to write it.
	 */
	public static Path write(Path folder, String address, List<User> users) throws IOException {
		if (Files.isDirectory(folder)) {
			try (Stream<Path> files = Files.list(folder)) {
				for (Path file : files.toList()) {
					Files.deleteIfExists(file);
				}
			}
		}
		if (users.isEmpty()) {
			return null;
		}
		Files.createDirectories(folder);
		for (String name : FILES) {
			try (InputStream file = SignInList.class.getResourceAsStream("signin/" + name)) {
				if (file == null) {
					throw new IOException("The sign in list's " + name + " is missing");
				}
				Files.copy(file, folder.resolve(name));
			}
		}
		Map<String, Object> signIn = new LinkedHashMap<>();
		signIn.put("address", address);
		List<Map<String, Object>> offered = new ArrayList<>();
		for (User user : users) {
			Map<String, Object> each = new LinkedHashMap<>();
			each.put("username", user.username());
			each.put("password", user.password());
			each.put("groups", user.groups());
			offered.add(each);
		}
		signIn.put("users", offered);
		// JSON is JavaScript, with the two line separators JSON allows escaped
		String json = mapper.writeValueAsString(signIn).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
		Files.writeString(folder.resolve(USERS_FILE), "const OFFICEASSISTANT_SIGNIN = " + json + ";\n");
		return folder;
	}

}
