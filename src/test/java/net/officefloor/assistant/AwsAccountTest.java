package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

/**
 * Tests {@link AwsAccount}, against a stand in for AWS's account plan and
 * pricing plan services.
 *
 * @author Daniel Sagenschneider
 */
public class AwsAccountTest {

	private static final StaticCredentialsProvider CREDENTIALS = StaticCredentialsProvider
			.create(AwsBasicCredentials.create("AKIA-TEST", "test-secret"));

	private HttpServer aws;

	private volatile String accountPlan = "PAID";

	private volatile List<String> subscriptions = List.of();

	private volatile int failWith = 0;

	@BeforeEach
	public void startAws() throws IOException {
		this.aws = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		this.aws.createContext("/", (exchange) -> {
			if (this.failWith > 0) {
				this.answer(exchange, this.failWith, "{\"message\":\"Refused\"}");
			} else if ("AWSFreeTierService.GetAccountPlanState"
					.equals(exchange.getRequestHeaders().getFirst("X-Amz-Target"))) {
				this.answer(exchange, 200, "{\"accountId\":\"123456789012\",\"accountPlanType\":\"" + this.accountPlan
						+ "\",\"accountPlanStatus\":\"ACTIVE\"}");
			} else if ("/v1/ListSubscriptions".equals(exchange.getRequestURI().getPath())) {
				this.answer(exchange, 200,
						"{\"subscriptionSummaries\":[" + String.join(",", this.subscriptions) + "]}");
			} else {
				this.answer(exchange, 404, "{\"message\":\"Unknown\"}");
			}
		});
		this.aws.start();
	}

	@AfterEach
	public void stopAws() {
		this.aws.stop(0);
	}

	private void answer(HttpExchange exchange, int status, String body) throws IOException {
		exchange.getRequestBody().readAllBytes();
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, bytes.length);
		exchange.getResponseBody().write(bytes);
		exchange.close();
	}

	private URI endpoint() {
		return URI.create("http://127.0.0.1:" + this.aws.getAddress().getPort());
	}

	private static String plan(String tier, String status) {
		return "{\"arn\":\"arn:aws:pricingplanmanager::123456789012:subscription/" + tier + status
				+ "\",\"planFamily\":\"CloudFront\",\"planTier\":\"" + tier + "\",\"status\":\"" + status + "\"}";
	}

	@Test
	public void costsAskedOfTheStandInByTheirOwnPath() {
		java.util.List<String> paths = new java.util.concurrent.CopyOnWriteArrayList<>();
		this.aws.createContext("/costs", (exchange) -> {
			String target = exchange.getRequestHeaders().getFirst("X-Amz-Target");
			paths.add(target.substring(target.indexOf('.') + 1));
			this.answer(exchange, target.endsWith("DescribeBudget") ? 400 : 200,
					target.endsWith("DescribeBudget") ? "{\"__type\":\"NotFoundException\"}" : "{}");
		});
		assertEquals("no_budget", net.officefloor.build.deployer.Costs.read(
				AwsAccount.access(CREDENTIALS, URI.create(this.endpoint() + AwsAccount.COSTS_PATH)),
				"arn:aws:iam::123456789012:user/person", java.time.Instant.now()).get("status"));
		assertEquals(List.of("DescribeBudget", "GetAccountPlanState", "GetFreeTierUsage"), paths);
	}

	@Test
	public void paidWithRoomForAFreePlan() {
		this.subscriptions = List.of(plan("FREE", "ACTIVE"), plan("FREE", "ACTIVE"), plan("PRO", "ACTIVE"));
		assertNull(AwsAccount.check(CREDENTIALS, this.endpoint()));
	}

	@Test
	public void freeAccountPlan() {
		this.accountPlan = "FREE";
		assertEquals(Release.FREE_ACCOUNT_PLAN, AwsAccount.check(CREDENTIALS, this.endpoint()));
	}

	@Test
	public void noFreePlanLeft() {
		this.subscriptions = List.of(plan("FREE", "ACTIVE"), plan("FREE", "ACTIVE"), plan("FREE", "PENDING_APPROVAL"));
		assertEquals(Release.NO_FREE_PLAN_LEFT, AwsAccount.check(CREDENTIALS, this.endpoint()));
	}

	@Test
	public void failedPlanTakesNoRoom() {
		this.subscriptions = List.of(plan("FREE", "ACTIVE"), plan("FREE", "ACTIVE"), plan("FREE", "FAILED"));
		assertNull(AwsAccount.check(CREDENTIALS, this.endpoint()));
	}

	@Test
	public void notKnownWhenRefused() {
		// Such as a session without the permission, so the deploy decides
		this.failWith = 403;
		assertNull(AwsAccount.check(CREDENTIALS, this.endpoint()));
	}

	@Test
	public void notKnownWhenNotConnected() {
		assertNull(AwsAccount.check(null, this.endpoint()));
	}

}
