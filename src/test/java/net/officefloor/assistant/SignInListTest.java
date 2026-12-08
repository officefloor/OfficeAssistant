package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the {@link SignInList} of the application's seed users, offered in its
 * window.
 *
 * @author Daniel Sagenschneider
 */
public class SignInListTest {

	@TempDir
	public Path folder;

	private Path users(String pool, String json) throws Exception {
		Path users = this.folder.resolve("project").resolve("seed").resolve("users");
		Files.createDirectories(users);
		return Files.writeString(users.resolve(pool + ".json"), json);
	}

	@Test
	public void readsTheSeedUsersOfEachPool() throws Exception {
		this.users("officecloud",
				"{ \"alice\": { \"password\": \"try-it-locally\", \"groups\": [ \"admin\" ] }, \"bob\": { \"password\": \"also\" } }");
		this.users("staff", "{ \"carol\": { \"password\": \"staff-only\", \"groups\": [ \"staff\", \"admin\" ] } }");
		this.users("broken", "{ not json");
		this.users("nopassword", "{ \"dave\": { \"groups\": [] } }");
		assertEquals(List.of(new SignInList.User("alice", "try-it-locally", List.of("admin")),
				new SignInList.User("bob", "also", List.of()),
				new SignInList.User("carol", "staff-only", List.of("staff", "admin"))),
				SignInList.read(this.folder.resolve("project")));
	}

	@Test
	public void noSeedUsers() {
		assertEquals(List.of(), SignInList.read(this.folder.resolve("project")));
		assertEquals(List.of(), SignInList.read(null));
	}

	@Test
	public void offersOnlySoMany() throws Exception {
		StringBuilder json = new StringBuilder("{");
		for (int i = 0; i < SignInList.MAX_USERS + 5; i++) {
			json.append((i == 0) ? "" : ",").append("\"user").append(i).append("\": { \"password\": \"p\" }");
		}
		this.users("many", json.append("}").toString());
		assertEquals(SignInList.MAX_USERS, SignInList.read(this.folder.resolve("project")).size());
	}

	@Test
	public void writesTheExtensionWithItsUsers() throws Exception {
		Path list = this.folder.resolve("list");
		Path written = SignInList.write(list, "https://localhost:8443",
				List.of(new SignInList.User("alice", "try-it-locally", List.of("admin"))));
		assertEquals(list, written);
		assertTrue(Files.readString(list.resolve("manifest.json")).contains("\"content_scripts\""));
		assertTrue(Files.readString(list.resolve("signin.js")).contains("OFFICEASSISTANT_SIGNIN"));
		assertEquals("const OFFICEASSISTANT_SIGNIN = {\"address\":\"https://localhost:8443\",\"users\":"
				+ "[{\"username\":\"alice\",\"password\":\"try-it-locally\",\"groups\":[\"admin\"]}]};\n",
				Files.readString(list.resolve(SignInList.USERS_FILE)));

		// Without seed users, none is loaded, and those written before are gone
		assertNull(SignInList.write(list, "https://localhost:8443", List.of()));
		assertFalse(Files.exists(list.resolve(SignInList.USERS_FILE)));
	}

	@Test
	public void neverShowsAPassword() {
		assertFalse(new SignInList.User("alice", "try-it-locally", List.of()).toString().contains("try-it-locally"));
	}

}
