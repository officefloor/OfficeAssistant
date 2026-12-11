package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests {@link AwsConsole}, with a stand in for AWS's federation.
 *
 * @author Daniel Sagenschneider
 */
public class AwsConsoleTest {

	private final List<String> asked = new ArrayList<>();

	private HttpServer federation;

	private volatile int status = 200;

	private URI federation() throws IOException {
		this.federation = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		this.federation.createContext("/federation", (exchange) -> {
			this.asked.add(exchange.getRequestURI().getRawQuery());
			byte[] answer = "{\"SigninToken\":\"token+/=\"}".getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(this.status, answer.length);
			exchange.getResponseBody().write(answer);
			exchange.close();
		});
		this.federation.start();
		return URI.create("http://127.0.0.1:" + this.federation.getAddress().getPort() + "/federation");
	}

	@AfterEach
	public void stop() {
		if (this.federation != null) {
			this.federation.stop(0);
		}
	}

	@Test
	public void signsInWithTheRolesSession() throws Exception {
		URI federation = this.federation();
		String page = AwsConsole.stackPage("ap-southeast-2", "shop-operations");
		String signIn = AwsConsole.signIn("AKIA", "secret", "session", page, federation);

		// The role's session exchanged for a sign in
		assertEquals(1, this.asked.size());
		String query = this.asked.get(0);
		assertTrue(query.startsWith("Action=getSigninToken&Session="), query);
		JsonNode session = JsonMapper.builder().build().readTree(
				URLDecoder.decode(query.substring("Action=getSigninToken&Session=".length()), StandardCharsets.UTF_8));
		assertEquals("AKIA", session.path("sessionId").asString());
		assertEquals("secret", session.path("sessionKey").asString());
		assertEquals("session", session.path("sessionToken").asString());

		// Signs in, opening the stack
		assertEquals(federation + "?Action=login&Issuer=OfficeAssistant&Destination="
				+ java.net.URLEncoder.encode(page, StandardCharsets.UTF_8) + "&SigninToken=token%2B%2F%3D", signIn);
	}

	@Test
	public void refused() throws Exception {
		this.status = 400;
		URI federation = this.federation();
		IOException failure = assertThrows(IOException.class,
				() -> AwsConsole.signIn("AKIA", "secret", "session", "https://console.aws.amazon.com/", federation));
		assertTrue(failure.getMessage().contains("400"), failure.getMessage());
		assertTrue(!failure.getMessage().contains("secret"), "Never the session");
	}

	@Test
	public void stackPage() {
		assertEquals("https://ap-southeast-2.console.aws.amazon.com/cloudformation/home?region=ap-southeast-2"
				+ "#/stacks?filteringText=shop-operations&filteringStatus=active&viewNested=true",
				AwsConsole.stackPage("ap-southeast-2", "shop-operations"));
	}

}
