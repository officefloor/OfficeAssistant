package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

	private static final String OTHER = "arn:aws:iam::210987654321:user/administrator";

	private static final ZoneId PERTH = ZoneId.of("Australia/Perth");

	private static final Instant NOW = Instant.parse("2026-12-15T01:00:00Z");

	@TempDir
	Path home;

	private String connectedAs = NEW_SIGN_UP;

	private final List<String> opened = new ArrayList<>();

	/**
	 * Costs AWS gives next, or <code>null</code> to fail.
	 */
	private Map<String, Object> aws = Map.of("status", "no_budget", "read", "2026-12-15T01:00:00Z");

	private final List<String> asked = new ArrayList<>();

	private final List<Runnable> behind = new ArrayList<>();

	private String said = "Your costs are fine.";

	private AwsCosts costs(Instant now) {
		return new AwsCosts(AwsCosts.file(this.home), () -> this.connectedAs, this.opened::add,
				Clock.fixed(now, PERTH), new AwsCosts.Aws() {

					@Override
					public Map<String, Object> read(String principal, Instant now) {
						AwsCostsTest.this.asked.add("read " + principal);
						if (AwsCostsTest.this.aws == null) {
							throw new IllegalStateException("Refused");
						}
						return AwsCostsTest.this.aws;
					}

					@Override
					public Map<String, Object> setBudget(String account, String amount, String email, Instant now) {
						AwsCostsTest.this.asked.add("set " + account + " " + amount + " " + email);
						return Map.of("status", "ten".equals(amount) ? "not_an_amount" : "set");
					}
				}, this.behind::add, (project, instruction) -> {
					this.asked.add(project + ": " + instruction);
					return new Release.Turn(null, this.said);
				});
	}

	/**
	 * Runs what was left to run behind the page.
	 */
	private void runBehind() {
		List<Runnable> tasks = List.copyOf(this.behind);
		this.behind.clear();
		tasks.forEach(Runnable::run);
	}

	private static Map<String, Object> read(Instant at) {
		return Map.of("status", "read", "budget", "10", "spent", "3.22", "read", at.toString());
	}

	/**
	 * The costs as the page is given them.
	 */
	private static String shown(AwsCosts costs) {
		return new tools.jackson.databind.ObjectMapper().writeValueAsString(costs.view());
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
		assertEquals("{\"status\":\"billing_page\",\"address\":\"https://settings.aws.com/billing\","
				+ "\"read\":\"2026-12-15T01:00:00Z\"}", shown(this.costs(NOW)));
		assertTrue(this.behind.isEmpty(), "AWS not asked");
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
	public void readBehindThePage() throws Exception {
		this.connectedAs = ADMINISTRATOR;
		this.aws = read(NOW);
		AwsCosts costs = this.costs(NOW);
		assertEquals("{\"status\":\"not_read\",\"reading\":true}", shown(costs), "Never waits on AWS");
		costs.view();
		assertEquals(1, this.behind.size(), "Read once at a time");
		this.runBehind();
		String shown = shown(costs);
		assertTrue(shown.contains("\"spent\":\"3.22\"") && !shown.contains("reading"), shown);
		assertFalse(shown.contains("123456789012"), "Without the account");
		assertTrue(this.kept().contains("123456789012"), "Kept with it");
		assertTrue(this.behind.isEmpty(), "Not read again today");

		// The next day, the figures of yesterday shown until read
		shown = shown(this.costs(NOW.plusSeconds(86400)));
		assertTrue(shown.contains("3.22") && shown.contains("reading"), shown);
	}

	@Test
	public void neverAnothersCosts() {
		this.connectedAs = ADMINISTRATOR;
		this.aws = read(NOW);
		AwsCosts costs = this.costs(NOW);
		costs.view();
		this.runBehind();
		this.connectedAs = OTHER;
		assertEquals("{\"status\":\"not_read\",\"reading\":true}", shown(costs));

		// Someone else connected while AWS was asked, so nothing of it kept
		this.connectedAs = NEW_SIGN_UP;
		this.runBehind();
		assertEquals("billing_page", costs.view().get("status"));
	}

	@Test
	public void notAskedAgainAtOnceOnceItFails() {
		this.connectedAs = ADMINISTRATOR;
		this.aws = null;
		AwsCosts costs = this.costs(NOW);
		costs.view();
		this.runBehind();
		assertEquals("{\"status\":\"not_read\"}", shown(costs));
		assertTrue(this.behind.isEmpty(), "Not asked every time the page looks");
		this.connectedAs = OTHER;
		costs.view();
		assertEquals(1, this.behind.size(), "Another account is");
	}

	@Test
	public void budgetNeededOnlyWhenKnownToHaveNone() {
		assertFalse(this.costs(NOW).isBudgetNeeded(), "New sign up");
		this.connectedAs = null;
		assertFalse(this.costs(NOW).isBudgetNeeded(), "Not connected");
		assertTrue(this.asked.isEmpty());
		this.connectedAs = ADMINISTRATOR;
		assertTrue(this.costs(NOW).isBudgetNeeded());
		this.aws = read(NOW);
		assertFalse(this.costs(NOW).isBudgetNeeded(), "Has one");
		this.aws = null;
		assertFalse(this.costs(NOW).isBudgetNeeded(), "Not known");
	}

	@Test
	public void setsTheBudgetThenReadsIt() throws Exception {
		AwsCosts costs = this.costs(NOW);
		assertEquals("billing_page", costs.setBudget("10", "person@shop.com"));
		this.connectedAs = null;
		assertEquals("not_connected", costs.setBudget("10", "person@shop.com"));
		this.connectedAs = ADMINISTRATOR;
		assertEquals("not_an_amount", costs.setBudget("ten", null));
		assertTrue(Files.notExists(AwsCosts.file(this.home)), "Nothing read");
		this.aws = read(NOW);
		assertEquals("set", costs.setBudget("10", "person@shop.com"));
		assertEquals(List.of("set 123456789012 ten null", "set 123456789012 10 person@shop.com",
				"read " + ADMINISTRATOR), this.asked);
		assertTrue(this.kept().contains("3.22"));
	}

	@Test
	public void asksTheAiOnceAtATime() {
		this.connectedAs = null;
		AwsCosts costs = this.costs(NOW);
		costs.advise("cake-orders");
		costs.advise("cake-orders");
		assertEquals(1, this.behind.size());
		assertEquals(true, costs.view().get("advising"));
		this.runBehind();
		assertEquals(List.of("cake-orders: " + AwsCosts.ADVICE), this.asked);
		assertEquals(Map.of("status", "not_read", "advice", "Your costs are fine."), costs.view());
		this.said = null;
		costs.advise("cake-orders");
		this.runBehind();
		assertEquals(AwsCosts.ADVICE_FAILED, costs.view().get("advice"));
	}

	@Test
	public void notKeptUntilConnected() {
		this.connectedAs = null;
		assertEquals("not_read", this.costs(NOW).view().get("status"));
		assertTrue(Files.notExists(AwsCosts.file(this.home)), "Nothing kept");
	}

	@Test
	public void opensTheBillingPage() {
		assertEquals("billing_page", this.costs(NOW).open());
		assertEquals(List.of("https://settings.aws.com/billing"), this.opened);
	}

	@Test
	public void opensBillingInTheConsoleOtherwise() {
		this.connectedAs = null;
		assertEquals("not_read", this.costs(NOW).open());
		assertTrue(this.opened.isEmpty());
		this.connectedAs = ADMINISTRATOR;
		assertEquals("billing_page", this.costs(NOW).open());
		assertEquals(List.of("https://console.aws.amazon.com/billing/home"), this.opened);
	}

	@Test
	public void forgottenOnDisconnect() {
		AwsCosts costs = this.costs(NOW);
		costs.view();
		costs.forget();
		this.connectedAs = null;
		assertEquals("not_read", costs.view().get("status"));
		assertTrue(Files.notExists(AwsCosts.file(this.home)));
	}

	@Test
	public void unreadableKeptAgain() throws Exception {
		Path file = AwsCosts.file(this.home);
		Files.createDirectories(file.getParent());
		Files.writeString(file, "half written");
		assertEquals("billing_page", this.costs(NOW).view().get("status"));
		this.connectedAs = null;
		Files.writeString(file, "half written");
		assertEquals("not_read", this.costs(NOW).view().get("status"), "Unreadable is not read");
	}

}
