package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the {@link AwsCosts}.
 *
 * @author Daniel Sagenschneider
 */
public class AwsCostsTest {

	private static final String NEW_SIGN_UP = "arn:aws:sts::123456789012:assumed-role/AccountFullAccessRole/person";

	private static final String ADMINISTRATOR = "arn:aws:iam::123456789012:user/administrator";

	private static final ZoneId PERTH = ZoneId.of("Australia/Perth");

	private static final Instant NOW = Instant.parse("2026-12-15T01:00:00Z");

	@TempDir
	Path home;

	private String connectedAs = NEW_SIGN_UP;

	private final List<String> opened = new ArrayList<>();

	private AwsCosts costs(Instant now) {
		return new AwsCosts(AwsCosts.file(this.home), () -> this.connectedAs, this.opened::add,
				Clock.fixed(now, PERTH));
	}

	private String kept() throws Exception {
		return Files.readString(AwsCosts.file(this.home));
	}

	@Test
	public void keptWhereOfficeBuildKeepsThem() {
		assertEquals(Path.of("/home/assistant/.officebuild/costs.json"), AwsCosts.file(Path.of("/home/assistant")));
	}

	@Test
	public void newSignUpOnTheBillingPage() throws Exception {
		assertEquals(new AwsCosts.View("billing_page", "https://settings.aws.com/billing"), this.costs(NOW).view());
		assertEquals("{\"status\":\"billing_page\",\"address\":\"https://settings.aws.com/billing\","
				+ "\"read\":\"2026-12-15T01:00:00Z\"}", this.kept(), "Kept for the AI's costs");
	}

	@Test
	public void keptOnceADay() throws Exception {
		this.costs(Instant.parse("2026-12-14T15:00:00Z")).view(); // 11pm in Perth
		this.costs(Instant.parse("2026-12-14T15:30:00Z")).view();
		assertTrue(this.kept().contains("2026-12-14T15:00:00Z"), "Not kept again the same day");
		this.costs(Instant.parse("2026-12-14T16:30:00Z")).view(); // after midnight in Perth
		assertTrue(this.kept().contains("2026-12-14T16:30:00Z"), "Kept again the next day");
	}

	@Test
	public void keptAgainForSomeoneElse() throws Exception {
		this.costs(NOW).view();
		this.connectedAs = ADMINISTRATOR;
		assertEquals(new AwsCosts.View("not_read", null), this.costs(NOW).view());
		assertTrue(this.kept().contains("not_read"), this.kept());
	}

	@Test
	public void notKeptUntilConnected() {
		this.connectedAs = null;
		assertEquals("not_read", this.costs(NOW).view().status());
		assertTrue(Files.notExists(AwsCosts.file(this.home)), "Nothing kept");
	}

	@Test
	public void opensTheBillingPage() {
		assertEquals("billing_page", this.costs(NOW).open());
		assertEquals(List.of("https://settings.aws.com/billing"), this.opened);
	}

	@Test
	public void opensNothingOtherwise() {
		this.connectedAs = ADMINISTRATOR;
		assertEquals("not_read", this.costs(NOW).open());
		this.connectedAs = null;
		assertEquals("not_read", this.costs(NOW).open());
		assertTrue(this.opened.isEmpty());
	}

	@Test
	public void forgottenOnDisconnect() {
		AwsCosts costs = this.costs(NOW);
		costs.view();
		costs.forget();
		this.connectedAs = null;
		assertEquals("not_read", costs.view().status());
		assertTrue(Files.notExists(AwsCosts.file(this.home)));
	}

	@Test
	public void unreadableKeptAgain() throws Exception {
		Path file = AwsCosts.file(this.home);
		Files.createDirectories(file.getParent());
		Files.writeString(file, "half written");
		assertEquals("billing_page", this.costs(NOW).view().status());
		this.connectedAs = null;
		Files.writeString(file, "half written");
		assertEquals("not_read", this.costs(NOW).view().status(), "Unreadable is not read");
	}

	@Test
	public void json() {
		assertEquals(Map.of("status", "billing_page", "address", "https://settings.aws.com/billing"),
				AwsCosts.json(new AwsCosts.View("billing_page", "https://settings.aws.com/billing")));
		assertEquals(Map.of("status", "not_read"), AwsCosts.json(new AwsCosts.View("not_read", null)));
	}

}
