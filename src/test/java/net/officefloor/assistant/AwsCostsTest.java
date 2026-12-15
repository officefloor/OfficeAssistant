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

	private static final String KEPT = "{\"status\":\"billing_page\",\"address\":\"https://settings.aws.com/billing\","
			+ "\"read\":\"%s\"}";

	private static final ZoneId PERTH = ZoneId.of("Australia/Perth");

	@TempDir
	Path home;

	private boolean isConnected = true;

	private Path project;

	private final List<Path> reads = new ArrayList<>();

	private final List<String> opened = new ArrayList<>();

	private final List<Runnable> waiting = new ArrayList<>();

	private AwsCosts costs(Instant now) {
		this.project = this.home.resolve("shop");
		Path file = AwsCosts.file(this.home);
		return new AwsCosts(file, () -> this.isConnected, () -> this.project, (folder, kept) -> {
			this.reads.add(folder);
			try {
				Files.createDirectories(kept.getParent());
				Files.writeString(kept, String.format(KEPT, now));
			} catch (Exception ex) {
				throw new AssertionError(ex);
			}
			return AwsCosts.BILLING_PAGE;
		}, this.opened::add, Clock.fixed(now, PERTH), this.waiting::add);
	}

	private void keep(Instant read) throws Exception {
		Path file = AwsCosts.file(this.home);
		Files.createDirectories(file.getParent());
		Files.writeString(file, String.format(KEPT, read));
	}

	private void runWaiting() {
		List<Runnable> run = new ArrayList<>(this.waiting);
		this.waiting.clear();
		run.forEach(Runnable::run);
	}

	@Test
	public void keptWhereOfficeBuildKeepsThem() {
		assertEquals(Path.of("/home/assistant/.officebuild/costs.json"), AwsCosts.file(Path.of("/home/assistant")));
	}

	@Test
	public void readOnceConnected() {
		Instant now = Instant.parse("2026-12-15T01:00:00Z");
		AwsCosts costs = this.costs(now);
		assertEquals(new AwsCosts.View("not_read", null), costs.view(), "Not yet read");
		assertEquals(1, this.waiting.size(), "Reading in the background");
		assertEquals(new AwsCosts.View("not_read", null), costs.view());
		assertEquals(1, this.waiting.size(), "Read once at a time");
		this.runWaiting();
		assertEquals(List.of(this.project), this.reads);
		assertEquals(new AwsCosts.View("billing_page", "https://settings.aws.com/billing"), costs.view());
		assertTrue(this.waiting.isEmpty(), "Read today, so AWS is asked no more");
	}

	@Test
	public void readAgainTheNextDay() throws Exception {
		// Read late on the 14th in Perth, so the 15th reads again
		this.keep(Instant.parse("2026-12-14T15:00:00Z"));
		AwsCosts costs = this.costs(Instant.parse("2026-12-14T16:30:00Z"));
		assertEquals("billing_page", costs.view().status(), "Kept is shown while read again");
		assertEquals(1, this.waiting.size(), "After midnight, read again");
	}

	@Test
	public void notReadUntilConnected() {
		this.isConnected = false;
		AwsCosts costs = this.costs(Instant.parse("2026-12-15T01:00:00Z"));
		assertEquals("not_read", costs.view().status());
		assertTrue(this.waiting.isEmpty(), "AWS not asked");
	}

	@Test
	public void notReadWithoutAProject() {
		AwsCosts costs = new AwsCosts(AwsCosts.file(this.home), () -> true, () -> null, (folder, file) -> {
			throw new AssertionError("Not read");
		}, this.opened::add, Clock.systemUTC(), this.waiting::add);
		assertEquals("not_read", costs.view().status());
		assertTrue(this.waiting.isEmpty(), "Read once there is a project");
	}

	@Test
	public void opensTheBillingPage() throws Exception {
		Instant now = Instant.parse("2026-12-15T01:00:00Z");
		this.keep(now);
		assertEquals("billing_page", this.costs(now).open());
		assertEquals(List.of("https://settings.aws.com/billing"), this.opened);
	}

	@Test
	public void opensNothingNotRead() {
		assertEquals("not_read", this.costs(Instant.parse("2026-12-15T01:00:00Z")).open());
		assertTrue(this.opened.isEmpty());
	}

	@Test
	public void forgottenOnDisconnect() throws Exception {
		Instant now = Instant.parse("2026-12-15T01:00:00Z");
		this.keep(now);
		AwsCosts costs = this.costs(now);
		costs.forget();
		this.isConnected = false;
		assertEquals("not_read", costs.view().status());
	}

	@Test
	public void unreadableIsNotRead() throws Exception {
		Path file = AwsCosts.file(this.home);
		Files.createDirectories(file.getParent());
		Files.writeString(file, "half written");
		this.isConnected = false;
		assertEquals("not_read", this.costs(Instant.parse("2026-12-15T01:00:00Z")).view().status());
	}

	@Test
	public void json() {
		assertEquals(Map.of("status", "billing_page", "address", "https://settings.aws.com/billing"),
				AwsCosts.json(new AwsCosts.View("billing_page", "https://settings.aws.com/billing")));
		assertEquals(Map.of("status", "not_read"), AwsCosts.json(new AwsCosts.View("not_read", null)));
	}

}
