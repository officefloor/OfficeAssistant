package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.time.Instant;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.profiles.ProfileFile;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.signin.internal.DpopIdentity;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests {@link AwsConnection}, with a stand in for AWS's sign in.
 *
 * @author Daniel Sagenschneider
 */
public class AwsConnectionTest {

	private static final JsonMapper mapper = JsonMapper.builder().build();

	private static final String PRINCIPAL = "arn:aws:iam::123456789012:user/person";

	private static final String ROOT = "arn:aws:iam::123456789012:root";

	/**
	 * Who AWS's sign in says signed in.
	 */
	private volatile String principal = PRINCIPAL;

	@TempDir
	Path home;

	private HttpServer aws;

	private String base;

	private final List<String> grants = new ArrayList<>();

	private final List<String> revoked = new ArrayList<>();

	private final AtomicReference<String> keyBound = new AtomicReference<>();

	private volatile String challenge;

	private volatile String refreshToken;

	private volatile long expiresIn = 3600;

	private volatile boolean sessionEnded = false;

	private volatile int endedStatus = 403;

	/**
	 * How long AWS takes to answer a refresh.
	 */
	private volatile long refreshMillis = 0;

	private volatile String failure = null;

	private final List<String> opened = new ArrayList<>();

	private volatile int closed = 0;

	private AwsConnection connection;

	@BeforeEach
	public void standInForAws() throws IOException {
		this.aws = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		this.base = "http://127.0.0.1:" + this.aws.getAddress().getPort();
		this.aws.createContext("/v1/token", this::token);
		this.aws.createContext("/v1/revoke", this::revoke);
		this.aws.start();
		this.connection = new AwsConnection(this.home, Region.US_EAST_1, URI.create(this.base), (address) -> {
			this.opened.add(address);
			this.challenge = AwsConnection.query(URI.create(address).getRawQuery()).get("code_challenge");
		}, () -> this.closed++);
	}

	@AfterEach
	public void stop() {
		this.connection.disconnect();
		this.aws.stop(0);
	}

	@Test
	public void notConnectedAtFirst() {
		assertEquals(AwsConnection.View.of("not_connected"), this.connection.view());
	}

	@Test
	public void rootIsKnown() {
		assertTrue(AwsConnection.isRoot(ROOT));
		assertTrue(AwsConnection.isRoot("arn:aws-cn:iam::123456789012:root"));
		assertFalse(AwsConnection.isRoot(PRINCIPAL));
		assertFalse(AwsConnection.isRoot("arn:aws:sts::123456789012:assumed-role/AccountFullAccessRole/person"));
		assertFalse(AwsConnection.isRoot(null));
	}

	@Test
	public void connectedAsRootOnlyMakesTheAdministrator() throws Exception {
		this.principal = ROOT;
		this.connection.connect();
		Map<String, String> query = AwsConnection.query(URI.create(this.opened.get(0)).getRawQuery());
		this.cameBack(query, "code=the-code&state=" + query.get("state"));
		assertEquals(new AwsConnection.View("root", null, "123456789012", ROOT, null), this.connection.view());

		// The administrator made, root's session ends, and the person connects again as it
		AwsConnection.Made made = new AwsConnection.Made("person", "123456789012");
		this.connection.administratorMade(made);
		assertEquals(made, this.connection.view().administrator());
		this.connection.disconnect();
		assertEquals(AwsConnection.View.of("not_connected").with(made), this.connection.view());

		// Root again, it is still said who to connect as
		this.connection.connect();
		query = AwsConnection.query(URI.create(this.opened.get(1)).getRawQuery());
		this.cameBack(query, "code=the-code&state=" + query.get("state"));
		assertEquals(new AwsConnection.View("root", null, "123456789012", ROOT, made), this.connection.view());

		// As the administrator, it is done with
		this.connection.disconnect();
		this.principal = PRINCIPAL;
		this.connection.connect();
		query = AwsConnection.query(URI.create(this.opened.get(2)).getRawQuery());
		this.cameBack(query, "code=the-code&state=" + query.get("state"));
		assertEquals(new AwsConnection.View("connected", null, "123456789012", PRINCIPAL, null), this.connection.view());
		this.connection.disconnect();
		assertNull(this.connection.view().administrator());
	}

	@Test
	public void connectsAsAwsLoginDoes() throws Exception {
		this.connection.connect();
		assertEquals("connecting", this.connection.view().state());

		// AWS's sign in opened in the web window
		assertEquals(1, this.opened.size());
		URI address = URI.create(this.opened.get(0));
		assertEquals(this.base + "/v1/authorize", address.getScheme() + "://" + address.getAuthority() + address.getPath());
		Map<String, String> query = AwsConnection.query(address.getRawQuery());
		assertEquals("code", query.get("response_type"));
		assertEquals("arn:aws:signin:::devtools/same-device", query.get("client_id"));
		assertEquals("SHA-256", query.get("code_challenge_method"));
		assertEquals("openid", query.get("scope"));
		assertNull(query.get("prompt"), "AWS's sign in, which offers making an account");
		assertTrue(query.get("redirect_uri").matches("http://127\\.0\\.0\\.1:\\d+/oauth/callback"),
				"Back to this computer: " + query.get("redirect_uri"));

		// Signed in, so the web window comes back
		String page = this.cameBack(query, "code=the-code&state=" + query.get("state"));
		assertTrue(page.contains("Connected to AWS"), page);
		assertEquals(List.of("authorization_code"), this.grants);
		assertEquals(new AwsConnection.View("connected", null, "123456789012", PRINCIPAL, null), this.connection.view());

		// Kept as aws login keeps it, for the owner only
		assertEquals(List.of("[default]", "login_session = " + PRINCIPAL, "region = us-east-1"),
				Files.readAllLines(this.connection.getConfigFile()));
		Path cache = this.connection.getCacheFile(PRINCIPAL);
		assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(cache)));
		JsonNode kept = mapper.readTree(Files.readAllBytes(cache));
		assertEquals("AKIA-FIRST", kept.path("accessToken").path("accessKeyId").asString());
		assertEquals("123456789012", kept.path("accessToken").path("accountId").asString());
		assertEquals("refresh-1", kept.path("refreshToken").asString());
		assertEquals("arn:aws:signin:::devtools/same-device", kept.path("clientId").asString());
		assertEquals("us-east-1", kept.path("signInRegion").asString());
		assertTrue(kept.path("dpopKey").asString().startsWith("-----BEGIN EC PRIVATE KEY-----\n"));

		// The callback no longer listens
		assertThrowsIo(() -> this.cameBack(query, "code=again&state=" + query.get("state")));

		// Read by the AWS SDK as a developer's aws login is, as OfficeBuild's deploy reads it
		System.setProperty("aws.loginCacheDirectory", this.connection.getCacheFolder().toString());
		try (ProfileCredentialsProvider profile = ProfileCredentialsProvider.builder()
				.profileFile(ProfileFile.builder().content(this.connection.getConfigFile())
						.type(ProfileFile.Type.CONFIGURATION).build())
				.profileName("default").build()) {
			assertEquals("AKIA-FIRST", profile.resolveCredentials().accessKeyId());
		} finally {
			System.clearProperty("aws.loginCacheDirectory");
		}
	}

	@Test
	public void awsWindowClosedOnceConnected() throws Exception {
		long shown = AwsConnection.closeMillis;
		AwsConnection.closeMillis = 0;
		try {
			this.signIn();
			for (int i = 0; (i < 50) && (this.closed == 0); i++) {
				Thread.sleep(20);
			}
			assertEquals(1, this.closed);
		} finally {
			AwsConnection.closeMillis = shown;
		}
	}

	@Test
	public void refreshedByTheSdkWithTheKeyKept() throws Exception {
		this.expiresIn = 60;
		this.signIn();

		// Expiring within minutes, so the SDK refreshes with the key kept
		assertEquals("connected", this.connection.view().state());
		assertEquals(List.of("authorization_code", "refresh_token"), this.grants);
		JsonNode kept = mapper.readTree(Files.readAllBytes(this.connection.getCacheFile(PRINCIPAL)));
		assertEquals("AKIA-REFRESHED", kept.path("accessToken").path("accessKeyId").asString());
		assertEquals("refresh-2", kept.path("refreshToken").asString());
	}

	@Test
	public void keyHasNoLeadingZeroForTheSdkToDrop() {
		// About one key in 128 would, so enough are made to always find one
		for (int i = 0; i < 5_000; i++) {
			ECPoint point = ((ECPublicKey) AwsConnection.newKey().getPublic()).getW();
			assertTrue(point.getAffineX().bitLength() > 248, "x fills its 32 bytes");
			assertTrue(point.getAffineY().bitLength() > 248, "y fills its 32 bytes");
		}
	}

	@Test
	public void endsWhenAwsEndsTheSession() throws Exception {
		this.expiresIn = 60;
		this.sessionEnded = true;
		this.signIn();
		assertEquals(new AwsConnection.View("ended", null, "123456789012", PRINCIPAL, null), this.connection.view());
	}

	@Test
	public void endsWhenAwsRefusesTheSessionAsUnauthorised() throws Exception {
		// As AWS answered in a real account, once the session had expired
		this.expiresIn = 60;
		this.sessionEnded = true;
		this.endedStatus = 401;
		this.signIn();
		assertEquals(new AwsConnection.View("ended", null, "123456789012", PRINCIPAL, null), this.connection.view());
	}

	@Test
	public void endsWhenAwsEndsTheSessionWhileConnected() throws Exception {
		// Refreshed while connected, then AWS ends the session, so the SDK keeps
		// the last keys past their expiry, which AWS refuses
		this.expiresIn = 1;
		this.signIn();
		assertEquals("connected", this.connection.view().state());
		this.sessionEnded = true;
		Thread.sleep(1_500);
		assertEquals(new AwsConnection.View("ended", null, "123456789012", PRINCIPAL, null), this.connection.view());
	}

	@Test
	public void pageNeverWaitsForAws() throws Exception {
		// AWS ended the session, and is slow to say so
		this.expiresIn = 60;
		this.sessionEnded = true;
		this.signIn();
		this.refreshMillis = 4_000;
		long began = System.nanoTime();
		assertFalse(this.connection.isKnownConnected(), "Not yet known, so nothing is started");
		assertEquals("connected", this.connection.viewKnown().state(), "As far as known");
		assertTrue(System.nanoTime() - began < Duration.ofSeconds(3).toNanos(), "Only briefly, for the first answer");

		// Nor is anything else held up while AWS is asked, such as by a release
		CompletableFuture<AwsConnection.View> asked = CompletableFuture.supplyAsync(this.connection::view);
		Thread.sleep(200);
		began = System.nanoTime();
		assertNotNull(this.connection.credentials());
		assertTrue(System.nanoTime() - began < Duration.ofMillis(500).toNanos(), "The connection is not held");
		AwsConnection.View ended = new AwsConnection.View("ended", null, "123456789012", PRINCIPAL, null);
		assertEquals(ended, asked.get(30, TimeUnit.SECONDS));

		// Once known, answered at once, and an ended session not asked of again each time
		Thread.sleep(4_500); // for any still asking
		int grants = this.grants.size();
		began = System.nanoTime();
		for (int i = 0; i < 20; i++) {
			assertEquals(ended, this.connection.viewKnown());
		}
		assertTrue(System.nanoTime() - began < Duration.ofMillis(500).toNanos(), "Answered at once");
		Thread.sleep(300);
		assertEquals(grants, this.grants.size(), "AWS not asked again");

		// Connected again, so of the new session at once
		this.refreshMillis = 0;
		this.sessionEnded = false;
		this.expiresIn = 3600;
		this.signIn();
		assertEquals("connected", this.connection.viewKnown().state());
		assertTrue(this.connection.isKnownConnected());
	}

	@Test
	public void connectedWhileAwsIsNotReached() throws Exception {
		this.expiresIn = 60;
		this.signIn();
		this.aws.stop(0);
		assertEquals("connected", this.connection.view().state(), "Not known to have ended");
	}

	@Test
	public void cancelledSigningIn() throws Exception {
		this.connection.connect();
		Map<String, String> query = AwsConnection.query(URI.create(this.opened.get(0)).getRawQuery());
		String page = this.cameBack(query, "error=access_denied&state=" + query.get("state"));
		assertTrue(page.contains("AWS was not connected"), page);
		assertEquals(new AwsConnection.View("failed", "cancelled", null, null, null), this.connection.view());
		assertTrue(this.grants.isEmpty());

		// Tried again
		this.connection.connect();
		assertEquals("connecting", this.connection.view().state());
	}

	@Test
	public void noPermissionToConnect() throws Exception {
		this.failure = "INSUFFICIENT_PERMISSIONS";
		this.connection.connect();
		Map<String, String> query = AwsConnection.query(URI.create(this.opened.get(0)).getRawQuery());
		this.cameBack(query, "code=the-code&state=" + query.get("state"));
		assertEquals(new AwsConnection.View("failed", "no_permission", null, null, null), this.connection.view());
		assertNull(this.connection.getLoginSession(), "Nothing kept");
	}

	@Test
	public void ignoresAnotherState() throws Exception {
		this.connection.connect();
		Map<String, String> query = AwsConnection.query(URI.create(this.opened.get(0)).getRawQuery());
		String page = this.cameBack(query, "code=the-code&state=another");
		assertTrue(page.contains("AWS was not connected"), page);
		assertTrue(this.grants.isEmpty(), "Not exchanged");
		assertEquals("connecting", this.connection.view().state(), "Still waiting for the person");
	}

	@Test
	public void givesUpWaiting() throws Exception {
		long waited = AwsConnection.connectMillis;
		AwsConnection.connectMillis = 0;
		try {
			this.connection.connect();
			assertEquals("not_connected", this.connection.view().state());
		} finally {
			AwsConnection.connectMillis = waited;
		}
	}

	@Test
	public void disconnectEndsTheSession() throws Exception {
		Files.createDirectories(this.home.resolve(".aws"));
		Files.writeString(this.connection.getConfigFile(), "[default]\nregion = eu-west-1\n\n[profile other]\nregion = us-east-1\n");
		this.signIn();
		assertEquals(List.of("[default]", "login_session = " + PRINCIPAL, "region = eu-west-1", "", "[profile other]",
				"region = us-east-1"), Files.readAllLines(this.connection.getConfigFile()), "Keeps all else");

		this.connection.disconnect();
		assertEquals(List.of("refresh-1"), this.revoked, "Asked AWS to end it");
		assertFalse(Files.exists(this.connection.getCacheFile(PRINCIPAL)));
		assertEquals(List.of("[default]", "region = eu-west-1", "", "[profile other]", "region = us-east-1"),
				Files.readAllLines(this.connection.getConfigFile()));
		assertEquals("not_connected", this.connection.view().state());
	}

	@Test
	public void narrowSignInTakesTheRoleWithTheSession() throws Exception {
		Files.createDirectories(this.home.resolve(".aws"));
		Files.writeString(this.connection.getConfigFile(), "[profile other]\nregion = us-east-1\n");
		this.signIn();
		String role = "arn:aws:iam::123456789012:role/shop-operations-NarrowRole-ABC123";
		this.connection.narrow(role);
		List<String> narrow = List.of("[profile " + AwsConnection.NARROW_PROFILE + "]", "role_arn = " + role,
				"source_profile = default", "duration_seconds = 3600", "region = us-east-1");
		List<String> written = Files.readAllLines(this.connection.getConfigFile());
		assertEquals(narrow, written.subList(written.size() - narrow.size(), written.size()));
		assertTrue(written.containsAll(List.of("[profile other]", "login_session = " + PRINCIPAL)), "Keeps all else");

		// Replaced, never added twice
		this.connection.narrow(role.replace("ABC123", "DEF456"));
		written = Files.readAllLines(this.connection.getConfigFile());
		assertEquals(1, written.stream().filter((line) -> line.contains(AwsConnection.NARROW_PROFILE)).count());
		assertTrue(written.contains("role_arn = " + role.replace("ABC123", "DEF456")), written.toString());

		// Read by the AWS SDK as a role taken with the session
		ProfileFile profiles = ProfileFile.builder().content(this.connection.getConfigFile())
				.type(ProfileFile.Type.CONFIGURATION).build();
		assertEquals("default", profiles.profile(AwsConnection.NARROW_PROFILE).orElseThrow()
				.property("source_profile").orElseThrow());

		// Only a role is written
		assertThrowsIo(() -> this.connection.narrow("not a role\n[default]"));

		// Forgotten once its stack is removed from AWS, keeping all else
		this.connection.forgetNarrow();
		written = Files.readAllLines(this.connection.getConfigFile());
		assertTrue(written.stream().noneMatch((line) -> line.contains(AwsConnection.NARROW_PROFILE)), written.toString());
		assertTrue(written.containsAll(List.of("[profile other]", "login_session = " + PRINCIPAL)), "Keeps all else");
	}

	@Test
	public void forgottenThoughAwsIsNotReached() throws Exception {
		this.signIn();
		this.aws.stop(0);
		this.connection.disconnect();
		assertFalse(Files.exists(this.connection.getCacheFile(PRINCIPAL)));
		assertEquals("not_connected", this.connection.view().state());
	}

	@Test
	public void keyKeptAsTheSdkReadsIt() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec("secp256r1"));
		for (int i = 0; i < 20; i++) {
			var key = generator.generateKeyPair();
			DpopIdentity identity = DpopIdentity
					.create(AwsConnection.pem((ECPublicKey) key.getPublic(), (ECPrivateKey) key.getPrivate()));
			assertEquals(((ECPrivateKey) key.getPrivate()).getS(), identity.getPrivateKey().getS());
			assertEquals(((ECPublicKey) key.getPublic()).getW(), identity.getPublicKey().getW());
		}
	}

	@Test
	public void accountOfWhoSignedIn() {
		assertEquals("123456789012", AwsConnection.accountOf("arn:aws:iam::123456789012:user/alice"));
		assertNull(AwsConnection.accountOf("not an arn"));
		assertNull(AwsConnection.accountOf(null));
	}

	/**
	 * Signs in, as the person does in the web window.
	 */
	private void signIn() throws Exception {
		this.connection.connect();
		Map<String, String> query = AwsConnection.query(URI.create(this.opened.get(this.opened.size() - 1)).getRawQuery());
		String page = this.cameBack(query, "code=the-code&state=" + query.get("state"));
		assertTrue(page.contains("Connected to AWS"), page);
	}

	private String cameBack(Map<String, String> query, String answer) throws Exception {
		java.net.HttpURLConnection connection = (java.net.HttpURLConnection) URI
				.create(query.get("redirect_uri") + "?" + answer).toURL().openConnection(java.net.Proxy.NO_PROXY);
		try (java.io.InputStream body = connection.getInputStream()) {
			return new String(body.readAllBytes(), StandardCharsets.UTF_8);
		} finally {
			connection.disconnect();
		}
	}

	private interface Call {
		void call() throws Exception;
	}

	private static void assertThrowsIo(Call call) {
		try {
			call.call();
		} catch (IOException ex) {
			return;
		} catch (Exception ex) {
			throw new AssertionError("Expected not to be reached", ex);
		}
		throw new AssertionError("Expected not to be reached");
	}

	/**
	 * Stands in for AWS's token endpoint, checking each proof as AWS does.
	 */
	private void token(HttpExchange exchange) throws IOException {
		try {
			JsonNode input = mapper.readTree(exchange.getRequestBody().readAllBytes());
			String grant = input.path("grantType").asString();
			this.grants.add(grant);
			assertEquals("arn:aws:signin:::devtools/same-device", input.path("clientId").asString());

			// The key proven on every request, and the same key on refreshing
			String key = this.checkProof(exchange.getRequestHeaders().getFirst("DPoP"));
			if ("authorization_code".equals(grant)) {
				assertEquals("the-code", input.path("code").asString());
				String verifier = input.path("codeVerifier").asString();
				assertEquals(this.challenge, Base64.getUrlEncoder().withoutPadding().encodeToString(
						MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII))),
						"PKCE");
				assertTrue(input.path("redirectUri").asString().endsWith("/oauth/callback"));
				if (this.failure != null) {
					this.answer(exchange, 403, "AccessDeniedException",
							"{\"error\":\"" + this.failure + "\",\"message\":\"Refused\"}");
					return;
				}
				this.keyBound.set(key);
				this.refreshToken = "refresh-1";
				this.answer(exchange, 200, null, this.tokens("AKIA-FIRST", this.refreshToken));
			} else {
				assertEquals("refresh_token", grant);
				assertEquals(this.keyBound.get(), key, "Bound to the key it was given with");
				Thread.sleep(this.refreshMillis);
				if (this.sessionEnded) {
					this.answer(exchange, this.endedStatus, "AccessDeniedException",
							"{\"error\":\"TOKEN_EXPIRED\",\"message\":\"Session ended\"}");
					return;
				}
				assertEquals(this.refreshToken, input.path("refreshToken").asString(), "The last given");
				this.refreshToken = "refresh-" + (this.grants.size());
				this.answer(exchange, 200, null, this.tokens("AKIA-REFRESHED", this.refreshToken));
			}
		} catch (Throwable ex) {
			ex.printStackTrace();
			this.answer(exchange, 500, "InternalServerException", "{\"message\":\"Stand in failed\"}");
		}
	}

	private String tokens(String accessKeyId, String refreshToken) {
		String identity = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes())
				+ "." + Base64.getUrlEncoder().withoutPadding()
						.encodeToString(("{\"sub\":\"" + this.principal + "\"}").getBytes(StandardCharsets.UTF_8))
				+ ".signature";
		return "{\"accessToken\":{\"accessKeyId\":\"" + accessKeyId
				+ "\",\"secretAccessKey\":\"secret\",\"sessionToken\":\"session\"},\"tokenType\":\"aws_sigv4\","
				+ "\"expiresIn\":" + this.expiresIn + ",\"refreshToken\":\"" + refreshToken + "\",\"idToken\":\""
				+ identity + "\"}";
	}

	/**
	 * Checks a DPoP proof, as AWS does.
	 *
	 * @return The key proven.
	 */
	private String checkProof(String proof) throws Exception {
		assertNotNull(proof, "DPoP proof");
		String[] parts = proof.split("\\.");
		Base64.Decoder decoder = Base64.getUrlDecoder();
		JsonNode header = mapper.readTree(decoder.decode(parts[0]));
		JsonNode payload = mapper.readTree(decoder.decode(parts[1]));
		assertEquals("dpop+jwt", header.path("typ").asString());
		assertEquals("ES256", header.path("alg").asString());
		JsonNode jwk = header.path("jwk");
		assertEquals("EC", jwk.path("kty").asString());
		assertEquals("P-256", jwk.path("crv").asString());
		assertEquals("POST", payload.path("htm").asString());
		assertEquals(this.base + "/v1/token", payload.path("htu").asString());
		assertTrue(Math.abs(Instant.now().getEpochSecond() - payload.path("iat").asLong()) < 60);
		assertFalse(payload.path("jti").asString().isEmpty());

		AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
		parameters.init(new ECGenParameterSpec("secp256r1"));
		PublicKey key = KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(
				new ECPoint(new BigInteger(1, decoder.decode(jwk.path("x").asString())),
						new BigInteger(1, decoder.decode(jwk.path("y").asString()))),
				parameters.getParameterSpec(ECParameterSpec.class)));
		Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
		signature.initVerify(key);
		signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
		assertTrue(signature.verify(decoder.decode(parts[2])), "Proof signed by its key");
		return jwk.path("x").asString() + jwk.path("y").asString();
	}

	/**
	 * Stands in for AWS revoking a refresh token, signed with the session's
	 * credentials.
	 */
	private void revoke(HttpExchange exchange) throws IOException {
		String authorization = exchange.getRequestHeaders().getFirst("Authorization");
		if ((authorization == null) || !authorization.startsWith("AWS4-HMAC-SHA256 Credential=AKIA-")) {
			this.answer(exchange, 403, "AccessDeniedException", "{\"message\":\"Not signed\"}");
			return;
		}
		JsonNode input = mapper.readTree(exchange.getRequestBody().readAllBytes());
		this.revoked.add(input.path("token").asString());
		this.answer(exchange, 200, null, "{}");
	}

	private void answer(HttpExchange exchange, int status, String errorType, String body) throws IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json");
		if (errorType != null) {
			exchange.getResponseHeaders().set("x-amzn-ErrorType", errorType);
		}
		exchange.sendResponseHeaders(status, bytes.length);
		try (OutputStream out = exchange.getResponseBody()) {
			out.write(bytes);
		}
	}

}
