package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Tests the {@link AwsAdministrator}.
 *
 * @author Daniel Sagenschneider
 */
public class AwsAdministratorTest {

	private String state = "root";

	private final List<String> done = new ArrayList<>();

	private final List<String> asked = new ArrayList<>();

	private Map<String, Object> answer = Map.of("status", "made", "account", "123456789012");

	private boolean isForgotten = true;

	private final AwsAdministrator administrator = new AwsAdministrator(new AwsAdministrator.Connection() {

		@Override
		public String state() {
			return AwsAdministratorTest.this.state;
		}

		@Override
		public void made(AwsConnection.Made made) {
			AwsAdministratorTest.this.done.add("made " + made.username() + " in " + made.account());
		}

		@Override
		public void disconnect() {
			AwsAdministratorTest.this.done.add("disconnect");
		}

		@Override
		public void connect() {
			AwsAdministratorTest.this.done.add("connect");
		}
	}, (username, password) -> {
		this.asked.add(username + ":" + password);
		return this.answer;
	}, () -> {
		this.done.add("forget sign in");
		return this.isForgotten;
	});

	@Test
	public void madeThenConnectsAgainAsIt() {
		assertEquals("made", this.administrator.make(" person ", "a-Secret-1"));
		assertEquals(List.of("person:a-Secret-1"), this.asked, "User name trimmed, password as typed");
		assertEquals(List.of("made person in 123456789012", "disconnect", "forget sign in", "connect"), this.done);
	}

	@Test
	public void connectsAgainEvenIfTheSignInIsNotForgotten() {
		this.isForgotten = false;
		assertEquals("made", this.administrator.make("person", "a-Secret-1"));
		assertEquals("connect", this.done.get(this.done.size() - 1));
	}

	@Test
	public void onlyAsRoot() {
		for (String state : List.of("connected", "not_connected", "connecting", "ended")) {
			this.state = state;
			assertEquals("not_root", this.administrator.make("person", "a-Secret-1"), state);
		}
		assertTrue(this.asked.isEmpty(), "Nothing made");
	}

	@Test
	public void needsANameAndPassword() {
		assertEquals("invalid_name", this.administrator.make("  ", "a-Secret-1"));
		assertEquals("weak_password", this.administrator.make("person", ""));
		assertTrue(this.asked.isEmpty(), "Nothing made");
	}

	@Test
	public void staysConnectedAsRootWhenNotMade() {
		for (String status : List.of("exists", "weak_password", "invalid_name", "not_connected")) {
			this.answer = Map.of("status", status);
			assertEquals(status, this.administrator.make("person", "a-Secret-1"));
		}
		this.answer = Map.of("status", "something_else", "message", "Not known");
		assertEquals("failed", this.administrator.make("person", "a-Secret-1"));
		assertTrue(this.done.isEmpty(), "Still connected as root: " + this.done);
	}

	@Test
	public void failsWhenOfficeBuildCanNotRun() {
		AwsAdministrator failing = new AwsAdministrator(new AwsAdministrator.Connection() {

			@Override
			public String state() {
				return "root";
			}

			@Override
			public void made(AwsConnection.Made made) {
			}

			@Override
			public void disconnect() {
			}

			@Override
			public void connect() {
			}
		}, (username, password) -> {
			throw new IllegalStateException("Maven not found");
		}, () -> true);
		assertEquals("failed", failing.make("person", "a-Secret-1"));
	}

}
