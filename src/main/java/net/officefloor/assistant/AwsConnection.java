package net.officefloor.assistant;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import com.sun.net.httpserver.HttpServer;

import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.signin.SigninClient;
import software.amazon.awssdk.services.signin.SigninClientBuilder;
import software.amazon.awssdk.services.signin.auth.LoginCredentialsProvider;
import software.amazon.awssdk.services.signin.endpoints.SigninEndpointProvider;
import software.amazon.awssdk.services.signin.model.AccessDeniedException;
import software.amazon.awssdk.services.signin.model.CreateOAuth2TokenResponseBody;
import software.amazon.awssdk.services.signin.model.OAuth2ErrorCode;
import software.amazon.awssdk.services.signin.model.SigninException;
import software.amazon.awssdk.utils.http.SdkHttpUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The person's connection to their AWS account, for going live and the
 * running costs.
 * <p>
 * The person signs in to AWS in the web window, which is theirs while they do,
 * the AI only seeing it, as <code>aws login</code> signs in: AWS's own sign in for developer tools, with PKCE, sending the web
 * window back to this computer with a code. A person with no account makes one
 * there first, on AWS's sign in page. The code is exchanged for
 * credentials lasting up to an hour, and a refresh token bound to a key kept
 * with it, until AWS's session ends, 12 hours by default.
 * <p>
 * The session is kept where <code>aws login</code> keeps it, in the settings
 * folder's <code>.aws</code>, with the default profile naming it, so OfficeBuild
 * and the AWS SDK use it as they use a developer's. Nothing longer lived is
 * kept, and no secret is ever written to a log or a message.
 *
 * @author Daniel Sagenschneider
 */
public class AwsConnection {

	/**
	 * AWS's public client for developer tools signing in on the same computer.
	 */
	static final String CLIENT_ID = "arn:aws:signin:::devtools/same-device";

	/**
	 * Path AWS sends the web window back to.
	 */
	static final String CALLBACK_PATH = "/oauth/callback";

	/**
	 * Longest the person has to sign in.
	 */
	static long connectMillis = 15 * 60 * 1000;

	/**
	 * How long the web window shows it connected before {@link #closer} runs.
	 */
	static long closeMillis = 3000;

	/**
	 * Region signed in to, as the session belongs to it.
	 */
	static final String SIGN_IN_REGION = "us-east-1";

	/**
	 * Base64 URL encoding without padding.
	 */
	/**
	 * Longest the page waits for AWS's first answer of a session.
	 */
	private static final long FIRST_ANSWER_MILLIS = 1500;

	/**
	 * How long an ended session is taken as ended before AWS is asked again.
	 */
	private static final Duration ASK_ENDED_AGAIN = Duration.ofSeconds(30);

	private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();

	/**
	 * {@link JsonMapper}.
	 */
	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * What the page is told of the connection.
	 *
	 * @param state         <code>not_connected</code>, <code>connecting</code>,
	 *                      <code>connected</code>, <code>root</code> when
	 *                      connected as the account's root user, which can do
	 *                      nothing but make the person's administrator,
	 *                      <code>ended</code> once AWS's session ends, or
	 *                      <code>failed</code>.
	 * @param reason        Why it failed: <code>cancelled</code>,
	 *                      <code>no_permission</code> or <code>failed</code>.
	 * @param account       Account connected to.
	 * @param principal     Who signed in, as AWS names them.
	 * @param administrator The administrator made from the root sign in, and its
	 *                      account, to connect again as, until connected as
	 *                      other than root. Otherwise <code>null</code>.
	 */
	public record View(String state, String reason, String account, String principal, Made administrator) {

		static View of(String state) {
			return new View(state, null, null, null, null);
		}

		View with(Made administrator) {
			return new View(this.state, this.reason, this.account, this.principal, administrator);
		}
	}

	/**
	 * The administrator made from a root sign in.
	 *
	 * @param username User name.
	 * @param account  Account it is in.
	 */
	public record Made(String username, String account) {
	}

	/**
	 * Indicates whether who signed in is an account's root user.
	 *
	 * @param principal Who signed in, as an ARN.
	 * @return <code>true</code> if root.
	 */
	static boolean isRoot(String principal) {
		return (principal != null) && principal.matches("arn:aws[\\w-]*:iam::\\d{12}:root");
	}

	/**
	 * Singleton used by the web server.
	 */
	private static AwsConnection singleton = null;

	/**
	 * Obtains the connection.
	 *
	 * @return {@link AwsConnection}.
	 */
	/**
	 * Environment variable naming a stand in for AWS's sign in, only ever given
	 * by the end to end tests, as AWS's own is used otherwise.
	 */
	public static final String SIGN_IN_VARIABLE = "OFFICEASSISTANT_AWS_SIGNIN";

	public static synchronized AwsConnection get() {
		if (singleton == null) {
			String signIn = System.getenv(SIGN_IN_VARIABLE);
			singleton = new AwsConnection(Path.of(System.getProperty("user.home")), Region.of(SIGN_IN_REGION),
					((signIn == null) || signIn.isBlank()) ? null : URI.create(signIn),
					(address) -> WebWindow.get().openPage(address), () -> WebMcp.get().done());
		}
		return singleton;
	}

	/**
	 * The person's home, holding <code>.aws</code>.
	 */
	private final Path home;

	/**
	 * Region signed in to.
	 */
	private final Region region;

	/**
	 * Address of AWS's sign in, or <code>null</code> for AWS's own for the
	 * Region.
	 */
	private final URI endpoint;

	/**
	 * Opens an address in the web window.
	 */
	private final Consumer<String> opener;

	/**
	 * Runs once connected, handing the web window back to the AI, which only
	 * saw it while the person signed in.
	 */
	private final Runnable closer;

	/**
	 * Listens for the web window coming back, while connecting.
	 */
	private HttpServer callback = null;

	/**
	 * When connecting ends without the web window coming back.
	 */
	private long connectingUntil = 0;

	/**
	 * Why the last connecting failed, until connecting again.
	 */
	private String failure = null;

	/**
	 * The administrator made from the root sign in, until connected as other
	 * than root.
	 */
	private Made administrator = null;

	/**
	 * Credentials of the session, refreshed as needed.
	 */
	private LoginCredentialsProvider credentials = null;

	/**
	 * Client of AWS's sign in for {@link #credentials}.
	 */
	private SigninClient credentialsClient = null;

	/**
	 * Whether AWS carries on the session of the {@link #credentials}.
	 */
	private Checking checking = null;

	/**
	 * Instantiate.
	 *
	 * @param home     The person's home, holding <code>.aws</code>.
	 * @param region   Region signed in to.
	 * @param endpoint Address of AWS's sign in, or <code>null</code> for AWS's
	 *                 own.
	 * @param opener   Opens an address in the web window.
	 * @param closer   Runs once connected.
	 */
	AwsConnection(Path home, Region region, URI endpoint, Consumer<String> opener, Runnable closer) {
		this.home = home;
		this.region = region;
		this.endpoint = endpoint;
		this.opener = opener;
		this.closer = closer;
	}

	/**
	 * Obtains the file naming the session, as the default profile.
	 *
	 * @return {@link Path}.
	 */
	Path getConfigFile() {
		return this.home.resolve(".aws").resolve("config");
	}

	/**
	 * Obtains the folder keeping the session.
	 *
	 * @return {@link Path}.
	 */
	Path getCacheFolder() {
		return this.home.resolve(".aws").resolve("login").resolve("cache");
	}

	/**
	 * Obtains the file keeping a session.
	 *
	 * @param loginSession Session, named by who signed in.
	 * @return {@link Path}.
	 */
	Path getCacheFile(String loginSession) {
		return this.getCacheFolder().resolve(hex(sha256(loginSession.getBytes(StandardCharsets.UTF_8))) + ".json");
	}

	/**
	 * Obtains the address of AWS's sign in.
	 *
	 * @return Address.
	 */
	private String getBase() {
		URI base = this.endpoint != null ? this.endpoint
				: SigninEndpointProvider.defaultProvider().resolveEndpoint((params) -> params.region(this.region))
						.join().url();
		String text = base.toString();
		return text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
	}

	/**
	 * Obtains a client of AWS's sign in.
	 *
	 * @param interceptor {@link ExecutionInterceptor}, or <code>null</code>.
	 * @return {@link SigninClient}.
	 */
	private SigninClient client(ExecutionInterceptor interceptor) {
		SigninClientBuilder builder = SigninClient.builder().region(this.region)
				.credentialsProvider(AnonymousCredentialsProvider.create())
				.httpClientBuilder(UrlConnectionHttpClient.builder());
		if (this.endpoint != null) {
			builder.endpointOverride(this.endpoint);
		}
		if (interceptor != null) {
			builder.overrideConfiguration((config) -> config.addExecutionInterceptor(interceptor));
		}
		return builder.build();
	}

	/**
	 * Obtains the session named by the default profile.
	 *
	 * @return Session, or <code>null</code> if not connected.
	 */
	String getLoginSession() {
		Path config = this.getConfigFile();
		if (!Files.isRegularFile(config)) {
			return null;
		}
		try {
			boolean isDefault = false;
			for (String line : Files.readAllLines(config, StandardCharsets.UTF_8)) {
				String trimmed = line.trim();
				if (trimmed.startsWith("[")) {
					isDefault = "[default]".equals(trimmed.replace(" ", ""));
				} else if (isDefault && trimmed.startsWith("login_session")) {
					int equals = trimmed.indexOf('=');
					if (equals > 0 && "login_session".equals(trimmed.substring(0, equals).trim())) {
						String session = trimmed.substring(equals + 1).trim();
						return session.isEmpty() ? null : session;
					}
				}
			}
			return null;
		} catch (IOException ex) {
			return null;
		}
	}

	/**
	 * Obtains the connection as it is now, asking AWS to carry the session on
	 * when its keys have run out. AWS can take seconds to answer, so this is
	 * for the release's own steps, never for a request of the page, which
	 * {@link #viewKnown()} is for.
	 *
	 * @return {@link View}.
	 */
	public View view() {
		for (;;) {
			Checking checking;
			synchronized (this) {
				View view = this.viewWithoutAws();
				if (view != null) {
					return this.withAdministrator(view);
				}
				checking = this.checking();
			}

			// Asked without holding the connection, so nothing else waits for AWS
			checking.ask();
			synchronized (this) {
				if (checking.credentials == this.credentials) {
					return this.withAdministrator(checking.view(checking.isEnded));
				}
			}
			// Connected otherwise meanwhile, so of the session it now is
		}
	}

	/**
	 * Obtains what the page is told of the connection, as last known, with AWS
	 * asked again behind it. The page asks often, and its other requests wait
	 * while one is answered, so it never waits for AWS, other than briefly for
	 * the first answer of a session.
	 *
	 * @return {@link View}.
	 */
	public View viewKnown() {
		Checking checking;
		synchronized (this) {
			View view = this.viewWithoutAws();
			if (view != null) {
				return this.withAdministrator(view);
			}
			checking = this.checking();
		}
		checking.askBehind();
		try {
			checking.answered.await(FIRST_ANSWER_MILLIS, TimeUnit.MILLISECONDS);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		synchronized (this) {
			// Not yet answered, so connected as far as known
			return this.withAdministrator(checking.view(checking.isEnded));
		}
	}

	/**
	 * Indicates whether known to be connected, without waiting for AWS, which is
	 * asked behind it. For what is asked often and starts something once
	 * connected, so not yet known is not connected.
	 *
	 * @return <code>true</code> if known to be connected.
	 */
	public boolean isKnownConnected() {
		Checking checking;
		synchronized (this) {
			if (this.viewWithoutAws() != null) {
				return false;
			}
			checking = this.checking();
		}
		checking.askBehind();
		return (checking.answered.getCount() == 0) && "connected".equals(checking.view(checking.isEnded).state());
	}

	/**
	 * Adds the administrator made, until connected as other than root.
	 */
	private View withAdministrator(View view) {
		if (this.administrator != null) {
			if ("connected".equals(view.state())) {
				// Connected as other than root, so done with
				this.administrator = null;
			} else {
				return view.with(this.administrator);
			}
		}
		return view;
	}

	/**
	 * Remembers the administrator made from the root sign in, so the page says
	 * who to connect again as.
	 *
	 * @param administrator {@link Made}.
	 */
	public synchronized void administratorMade(Made administrator) {
		this.administrator = administrator;
	}

	/**
	 * Obtains the view when known without asking AWS.
	 *
	 * @return {@link View}, or <code>null</code> when it depends on whether AWS
	 *         carries the session on.
	 */
	private View viewWithoutAws() {

		// Connecting until the web window comes back, or the person gives up
		if (this.callback != null) {
			if (System.currentTimeMillis() < this.connectingUntil) {
				return View.of("connecting");
			}
			this.stopListening();
		}
		if (this.failure != null) {
			return new View("failed", this.failure, null, null, null);
		}

		// Connected while AWS's session lasts
		String session = this.getLoginSession();
		if ((session == null) || !Files.isRegularFile(this.getCacheFile(session))) {
			return View.of("not_connected");
		}
		return null;
	}

	/**
	 * Obtains the {@link Checking} of the session connected, a new one once
	 * connected otherwise.
	 */
	private Checking checking() {
		String session = this.getLoginSession();
		LoginCredentialsProvider provider = this.getCredentials(session);
		if ((this.checking == null) || (this.checking.credentials != provider)) {
			this.checking = new Checking(session, provider);
		}
		return this.checking;
	}

	/**
	 * Whether AWS still carries a session on, as last answered.
	 */
	private static class Checking {

		private final String session;

		private final LoginCredentialsProvider credentials;

		/**
		 * Let go once AWS first answers, or is not reached.
		 */
		private final CountDownLatch answered = new CountDownLatch(1);

		private final AtomicBoolean isAsking = new AtomicBoolean(false);

		private volatile boolean isEnded = false;

		/**
		 * When AWS refused, by {@link System#nanoTime()}.
		 */
		private volatile long endedAt = 0;

		private Checking(String session, LoginCredentialsProvider credentials) {
			this.session = session;
			this.credentials = credentials;
		}

		private void ask() {
			try {
				this.credentials.resolveCredentials();
				this.isEnded = false;
			} catch (SdkException ex) {
				// AWS refusing answers as the service, such as 401 once expired, or
				// wrapped by the SDK's refresh, such as 403. Otherwise not reached,
				// so connected as far as known
				this.endedAt = System.nanoTime();
				this.isEnded = isRefused(ex);
			} catch (IllegalStateException ex) {
				// Closed, as connected otherwise meanwhile
			} finally {
				this.answered.countDown();
			}
		}

		private void askBehind() {
			if (this.isEnded && ((System.nanoTime() - this.endedAt) < ASK_ENDED_AGAIN.toNanos())) {
				return; // ended until connected again, unless AWS only had trouble
			}
			if (!this.isAsking.compareAndSet(false, true)) {
				return;
			}
			Thread thread = new Thread(() -> {
				try {
					this.ask();
				} finally {
					this.isAsking.set(false);
				}
			}, "Asking AWS whether the session carries on");
			thread.setDaemon(true);
			thread.start();
		}

		private View view(boolean isEnded) {
			return new View(isEnded ? "ended" : (isRoot(this.session) ? "root" : "connected"), null,
					accountOf(this.session), this.session, null);
		}
	}

	/**
	 * Indicates whether AWS refused to carry on the session, rather than not
	 * being reached.
	 *
	 * @param ex Failure.
	 * @return <code>true</code> if refused.
	 */
	private static boolean isRefused(Throwable ex) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			if (cause instanceof SigninException) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Obtains the credentials of the session the person connected, for
	 * OfficeAssistant's own fixed steps, never the AI.
	 *
	 * @return Credentials, or <code>null</code> if not connected.
	 */
	public synchronized software.amazon.awssdk.auth.credentials.AwsCredentialsProvider credentials() {
		String session = this.getLoginSession();
		if ((session == null) || !Files.isRegularFile(this.getCacheFile(session))) {
			return null;
		}
		return this.getCredentials(session);
	}

	/**
	 * Obtains the credentials of the session.
	 *
	 * @param session Session.
	 * @return {@link LoginCredentialsProvider}.
	 */
	private LoginCredentialsProvider getCredentials(String session) {
		if (this.credentials == null) {
			this.credentialsClient = this.client(null);
			this.credentials = LoginCredentialsProvider.builder().loginSession(session)
					.signinClient(this.credentialsClient).tokenCacheLocation(this.getCacheFolder()).build();
		}
		return this.credentials;
	}

	/**
	 * Forgets the credentials held, as the session changed.
	 */
	private void forgetCredentials() {
		if (this.credentials != null) {
			this.credentials.close();
			this.credentials = null;
		}
		if (this.credentialsClient != null) {
			this.credentialsClient.close();
			this.credentialsClient = null;
		}
	}

	/**
	 * Starts connecting: listens for the web window coming back, then opens
	 * AWS's sign in in it, where a person with no account makes one.
	 *
	 * @throws IOException If can not listen.
	 */
	public void connect() throws IOException {
		String address;
		synchronized (this) {
			this.stopListening();
			this.failure = null;

			// Proof that whoever comes back is who started
			String verifier = verifier();
			String challenge = B64URL.encodeToString(sha256(verifier.getBytes(StandardCharsets.US_ASCII)));
			String state = UUID.randomUUID().toString();

			// Listen on a port of the system's choosing, inside the container only
			HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			String redirect = "http://127.0.0.1:" + server.getAddress().getPort() + CALLBACK_PATH;
			server.createContext(CALLBACK_PATH, (exchange) -> {
				Map<String, String> query = query(exchange.getRequestURI().getRawQuery());
				boolean connected = this.cameBack(server, query, state, verifier, redirect);
				byte[] body = page(connected).getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
				exchange.sendResponseHeaders(200, body.length);
				try (OutputStream out = exchange.getResponseBody()) {
					out.write(body);
				}
			});
			server.start();
			this.callback = server;
			this.connectingUntil = System.currentTimeMillis() + connectMillis;

			address = this.getBase() + "/v1/authorize?response_type=code&client_id=" + encode(CLIENT_ID) + "&state="
					+ state + "&code_challenge_method=SHA-256&scope=openid&redirect_uri=" + encode(redirect)
					+ "&code_challenge=" + challenge;
		}
		this.opener.accept(address);
	}

	/**
	 * The web window came back from AWS's sign in.
	 *
	 * @param server   Listening for it.
	 * @param query    What it came back with.
	 * @param state    State sent.
	 * @param verifier PKCE verifier.
	 * @param redirect Address it came back to.
	 * @return <code>true</code> if connected.
	 */
	private boolean cameBack(HttpServer server, Map<String, String> query, String state, String verifier,
			String redirect) {
		synchronized (this) {
			if ((this.callback != server) || !state.equals(query.get("state"))) {
				// Not from this connecting, so ignored
				return false;
			}
		}
		String failed = null;
		String code = query.get("code");
		if (code == null) {
			failed = "cancelled";
		} else {
			try {
				this.exchange(code, verifier, redirect);
			} catch (AccessDeniedException ex) {
				failed = (ex.error() == OAuth2ErrorCode.INSUFFICIENT_PERMISSIONS) ? "no_permission" : "failed";
				System.err.println("AWS refused to connect: " + ex.error());
			} catch (RuntimeException | IOException ex) {
				failed = "failed";
				System.err.println("AWS could not be connected: " + ex.getClass().getSimpleName());
			}
		}
		synchronized (this) {
			if (this.callback == server) {
				this.failure = failed;
				this.callback = null;
				if (failed == null) {
					// Closed a moment after it says so, as the person has nothing more to do there
					Thread closing = new Thread(() -> {
						try {
							Thread.sleep(closeMillis);
						} catch (InterruptedException ex) {
							return;
						}
						this.closer.run();
					}, "Close the web window");
					closing.setDaemon(true);
					closing.start();
				}

				// Stopped once it has answered the web window
				Thread stopping = new Thread(() -> server.stop(1), "Stop listening for AWS's sign in");
				stopping.setDaemon(true);
				stopping.start();
			}
		}
		return failed == null;
	}

	/**
	 * Makes the key binding the refresh token to this computer.
	 * <p>
	 * AWS's SDK drops a leading zero byte of the public key as it refreshes,
	 * rather than keeping each coordinate at 32 bytes, so AWS would be given a
	 * different key to the one the session is bound to. About one key in 128 has
	 * one, so another is made in its place.
	 *
	 * @return Key, with no leading zero byte in its public key.
	 */
	static KeyPair newKey() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
			generator.initialize(new ECGenParameterSpec("secp256r1"));
			KeyPair key;
			ECPublicKey publicKey;
			do {
				key = generator.generateKeyPair();
				publicKey = (ECPublicKey) key.getPublic();
			} while ((publicKey.getW().getAffineX().bitLength() <= 248)
					|| (publicKey.getW().getAffineY().bitLength() <= 248));
			return key;
		} catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * Exchanges the code for the session, keeping it as <code>aws login</code>
	 * keeps it.
	 *
	 * @param code     Code.
	 * @param verifier PKCE verifier.
	 * @param redirect Address the web window came back to.
	 * @throws IOException If fails to keep the session.
	 */
	private void exchange(String code, String verifier, String redirect) throws IOException {

		// The key binding the refresh token to this computer
		KeyPair key = newKey();
		ECPublicKey publicKey = (ECPublicKey) key.getPublic();
		ECPrivateKey privateKey = (ECPrivateKey) key.getPrivate();

		// Exchange, proving the key
		CreateOAuth2TokenResponseBody token;
		try (SigninClient client = this.client(new ExecutionInterceptor() {
			@Override
			public SdkHttpRequest modifyHttpRequest(Context.ModifyHttpRequest context,
					ExecutionAttributes executionAttributes) {
				SdkHttpRequest request = context.httpRequest();
				String target = request.protocol() + "://" + request.host()
						+ (SdkHttpUtils.isUsingStandardPort(request.protocol(), request.port()) ? ""
								: ":" + request.port())
						+ request.encodedPath();
				return request.toBuilder().putHeader("DPoP", proof(publicKey, privateKey, request.method().name(), target))
						.build();
			}
		})) {
			token = client.createOAuth2Token((request) -> request.tokenInput((input) -> input.clientId(CLIENT_ID)
					.grantType("authorization_code").code(code).codeVerifier(verifier).redirectUri(redirect)))
					.tokenOutput();
		}

		// Who signed in, from the identity token
		JsonNode identity = mapper.readTree(Base64.getUrlDecoder().decode(token.idToken().split("\\.")[1]));
		String session = identity.path("sub").asString();
		String account = accountOf(session);
		if (account == null) {
			throw new IOException("No account in the identity token");
		}

		// Keep the session as aws login keeps it
		Map<String, Object> credentials = new LinkedHashMap<>();
		credentials.put("accessKeyId", token.accessToken().accessKeyId());
		credentials.put("secretAccessKey", token.accessToken().secretAccessKey());
		credentials.put("sessionToken", token.accessToken().sessionToken());
		credentials.put("accountId", account);
		credentials.put("expiresAt", Instant.now().plusSeconds(token.expiresIn()).toString());
		Map<String, Object> kept = new LinkedHashMap<>();
		kept.put("accessToken", credentials);
		kept.put("tokenType", token.tokenType());
		kept.put("clientId", CLIENT_ID);
		kept.put("refreshToken", token.refreshToken());
		kept.put("idToken", token.idToken());
		kept.put("dpopKey", pem(publicKey, privateKey));
		kept.put("signInRegion", this.region.id());
		synchronized (this) {
			this.forgetCredentials();
			writeOwnerOnly(this.getCacheFile(session), mapper.writeValueAsBytes(kept));
			this.setLoginSession(session);
		}
	}

	/**
	 * Profile of the narrow sign in, taking the operations stack's narrow role
	 * with the person's session, the default profile.
	 */
	public static final String NARROW_PROFILE = "officeassistant-narrow";

	/**
	 * Readies the narrow sign in OfficeAssistant uses day to day: a profile
	 * taking the role with the person's session. The AWS SDK takes the role for
	 * an hour, the most AWS allows a role taken from another role's session, and
	 * takes it again before the hour ends, as the session renews itself with its
	 * refresh token, so it lasts as long as the session. Nothing more is kept.
	 *
	 * @param role ARN of the narrow role.
	 * @throws IOException If fails to write.
	 */
	public synchronized void narrow(String role) throws IOException {
		writeNarrow(this.getConfigFile(), role, this.region.id());
	}

	/**
	 * Writes the narrow profile into the configuration, replacing any there,
	 * keeping all else.
	 *
	 * @param config File of the configuration.
	 * @param role   ARN of the narrow role.
	 * @param region Region of the sign in, where the role is taken.
	 * @throws IOException If fails to write.
	 */
	static void writeNarrow(Path config, String role, String region) throws IOException {
		if ((role == null) || !role.matches("arn:aws:iam::\\d{12}:role/[\\w+=,.@/-]+")) {
			throw new IOException("Not a role: " + role);
		}
		List<String> written = withoutNarrow(config);
		written.addAll(List.of("[profile " + NARROW_PROFILE + "]", "role_arn = " + role, "source_profile = default",
				"duration_seconds = 3600", "region = " + region));
		Files.createDirectories(config.getParent());
		Files.write(config, written, StandardCharsets.UTF_8);
	}

	/**
	 * Forgets the narrow sign in, as the operations stack with its role was
	 * removed from AWS.
	 *
	 * @throws IOException If fails to write.
	 */
	public synchronized void forgetNarrow() throws IOException {
		removeNarrow(this.getConfigFile());
	}

	/**
	 * Removes the narrow profile from the configuration, keeping all else.
	 *
	 * @param config File of the configuration.
	 * @throws IOException If fails to write.
	 */
	static void removeNarrow(Path config) throws IOException {
		if (Files.isRegularFile(config)) {
			Files.write(config, withoutNarrow(config), StandardCharsets.UTF_8);
		}
	}

	/**
	 * Reads the lines of the configuration, leaving out the narrow profile.
	 */
	private static List<String> withoutNarrow(Path config) throws IOException {
		List<String> lines = Files.isRegularFile(config) ? Files.readAllLines(config, StandardCharsets.UTF_8)
				: new ArrayList<>();
		List<String> kept = new ArrayList<>();
		boolean isNarrow = false;
		for (String line : lines) {
			String trimmed = line.trim();
			if (trimmed.startsWith("[")) {
				isNarrow = ("[profile " + NARROW_PROFILE + "]").equals(trimmed.replaceAll("\\s+", " "));
			}
			if (!isNarrow) {
				kept.add(line);
			}
		}
		return kept;
	}

	/**
	 * Disconnects: asks AWS to end the session, then forgets it.
	 */
	public void disconnect() {
		synchronized (this) {
			this.stopListening();
			this.failure = null;
		}
		String session = this.getLoginSession();
		if (session == null) {
			return;
		}
		Path cache = this.getCacheFile(session);

		// Ask AWS to end the session, as far as it can be reached
		try {
			JsonNode kept = mapper.readTree(Files.readAllBytes(cache));
			String refreshToken = kept.path("refreshToken").asString();
			try (SigninClient client = this.revokeClient(session)) {
				client.revokeOAuth2TokenWithIAM((request) -> request.token(refreshToken));
			}
		} catch (IOException | RuntimeException ex) {
			System.err.println("AWS's session could not be ended there, so is forgotten here: "
					+ ex.getClass().getSimpleName());
		}

		// Forget it
		synchronized (this) {
			this.forgetCredentials();
			try {
				Files.deleteIfExists(cache);
				this.setLoginSession(null);
			} catch (IOException ex) {
				System.err.println("The AWS session could not be forgotten");
			}
		}
	}

	/**
	 * Obtains a client of AWS's sign in, signing with the session's
	 * credentials.
	 *
	 * @param session Session.
	 * @return {@link SigninClient}.
	 */
	private SigninClient revokeClient(String session) {
		SigninClientBuilder builder = SigninClient.builder().region(this.region)
				.credentialsProvider(StaticCredentialsProvider.create(this.getCredentials(session).resolveCredentials()))
				.httpClientBuilder(UrlConnectionHttpClient.builder());
		if (this.endpoint != null) {
			builder.endpointOverride(this.endpoint);
		}
		return builder.build();
	}

	/**
	 * Stops listening for the web window.
	 */
	private synchronized void stopListening() {
		if (this.callback != null) {
			this.callback.stop(0);
			this.callback = null;
		}
	}

	/**
	 * Names the session in the default profile, keeping all else in the file.
	 *
	 * @param session Session, or <code>null</code> to remove it.
	 * @throws IOException If fails to write.
	 */
	private void setLoginSession(String session) throws IOException {
		Path config = this.getConfigFile();
		List<String> lines = Files.isRegularFile(config) ? Files.readAllLines(config, StandardCharsets.UTF_8)
				: new ArrayList<>();
		List<String> written = new ArrayList<>();
		boolean isDefault = false;
		boolean hasDefault = false;
		boolean hasRegion = false;
		for (String line : lines) {
			String trimmed = line.trim();
			if (trimmed.startsWith("[")) {
				isDefault = "[default]".equals(trimmed.replace(" ", ""));
			} else if (isDefault && "region".equals(trimmed.split("=", 2)[0].trim())) {
				hasRegion = true;
			}
		}
		isDefault = false;
		for (String line : lines) {
			String trimmed = line.trim();
			if (trimmed.startsWith("[")) {
				isDefault = "[default]".equals(trimmed.replace(" ", ""));
				written.add(line);
				if (isDefault) {
					hasDefault = true;
					if (session != null) {
						written.add("login_session = " + session);
						if (!hasRegion) {
							// The SDK finds the sign in's Region from the profile
							written.add("region = " + this.region.id());
						}
					}
				}
			} else if (isDefault && trimmed.startsWith("login_session")
					&& "login_session".equals(trimmed.split("=", 2)[0].trim())) {
				// Replaced
			} else {
				written.add(line);
			}
		}
		if (!hasDefault && session != null) {
			written.addAll(0, List.of("[default]", "login_session = " + session, "region = " + this.region.id()));
		}
		Files.createDirectories(config.getParent());
		Files.write(config, written, StandardCharsets.UTF_8);
	}

	/**
	 * Obtains the account from who signed in.
	 *
	 * @param principal Who signed in, as an ARN.
	 * @return Account, or <code>null</code>.
	 */
	static String accountOf(String principal) {
		String[] parts = (principal == null) ? new String[0] : principal.split(":");
		return (parts.length > 4) && parts[4].matches("\\d{12}") ? parts[4] : null;
	}

	/**
	 * Writes a file only its owner may read, replacing any there.
	 *
	 * @param file    File.
	 * @param content Content.
	 * @throws IOException If fails to write.
	 */
	private static void writeOwnerOnly(Path file, byte[] content) throws IOException {
		Path folder = file.getParent();
		Files.createDirectories(folder);
		Path temporary = Files.createTempFile(folder, "session-", ".tmp",
				PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
		try {
			Files.write(temporary, content);
			Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} finally {
			Files.deleteIfExists(temporary);
		}
	}

	/**
	 * Creates the DPoP proof of the key, for a request.
	 *
	 * @param publicKey  Public key.
	 * @param privateKey Private key.
	 * @param method     HTTP method.
	 * @param target     Address of the request, without its query.
	 * @return Proof.
	 */
	static String proof(ECPublicKey publicKey, ECPrivateKey privateKey, String method, String target) {
		Map<String, Object> jwk = new LinkedHashMap<>();
		jwk.put("kty", "EC");
		jwk.put("x", B64URL.encodeToString(fixed(publicKey.getW().getAffineX())));
		jwk.put("y", B64URL.encodeToString(fixed(publicKey.getW().getAffineY())));
		jwk.put("crv", "P-256");
		Map<String, Object> header = new LinkedHashMap<>();
		header.put("typ", "dpop+jwt");
		header.put("alg", "ES256");
		header.put("jwk", jwk);
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("jti", UUID.randomUUID().toString());
		payload.put("htm", method);
		payload.put("htu", target);
		payload.put("iat", Instant.now().getEpochSecond());
		String message = B64URL.encodeToString(mapper.writeValueAsBytes(header)) + "."
				+ B64URL.encodeToString(mapper.writeValueAsBytes(payload));
		try {
			Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
			signature.initSign(privateKey);
			signature.update(message.getBytes(StandardCharsets.US_ASCII));
			return message + "." + B64URL.encodeToString(signature.sign());
		} catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * Writes the key as <code>aws login</code> keeps it: an RFC 5915 EC private
	 * key with its curve and public key, in PEM.
	 *
	 * @param publicKey  Public key.
	 * @param privateKey Private key.
	 * @return PEM.
	 */
	static String pem(ECPublicKey publicKey, ECPrivateKey privateKey) {
		byte[] point = new byte[66];
		point[1] = 4; // No unused bits, then an uncompressed point
		System.arraycopy(fixed(publicKey.getW().getAffineX()), 0, point, 2, 32);
		System.arraycopy(fixed(publicKey.getW().getAffineY()), 0, point, 34, 32);
		byte[] prime256v1 = { 0x06, 0x08, 0x2a, (byte) 0x86, 0x48, (byte) 0xce, 0x3d, 0x03, 0x01, 0x07 };
		byte[] der = tlv(0x30, concat(new byte[] { 0x02, 0x01, 0x01 }, tlv(0x04, fixed(privateKey.getS())),
				tlv(0xa0, prime256v1), tlv(0xa1, tlv(0x03, point))));
		return "-----BEGIN EC PRIVATE KEY-----\n"
				+ Base64.getMimeEncoder(64, new byte[] { '\n' }).encodeToString(der)
				+ "\n-----END EC PRIVATE KEY-----\n";
	}

	private static byte[] tlv(int tag, byte[] value) {
		byte[] out = new byte[value.length + 2];
		out[0] = (byte) tag;
		out[1] = (byte) value.length; // Each part is shorter than 128 bytes
		System.arraycopy(value, 0, out, 2, value.length);
		return out;
	}

	private static byte[] concat(byte[]... parts) {
		int length = 0;
		for (byte[] part : parts) {
			length += part.length;
		}
		byte[] out = new byte[length];
		int at = 0;
		for (byte[] part : parts) {
			System.arraycopy(part, 0, out, at, part.length);
			at += part.length;
		}
		return out;
	}

	private static byte[] fixed(BigInteger value) {
		byte[] raw = value.toByteArray();
		byte[] out = new byte[32];
		int copy = Math.min(raw.length, 32);
		System.arraycopy(raw, raw.length - copy, out, 32 - copy, copy);
		return out;
	}

	private static String verifier() {
		String characters = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~";
		SecureRandom random = new SecureRandom();
		StringBuilder verifier = new StringBuilder();
		for (int i = 0; i < 64; i++) {
			verifier.append(characters.charAt(random.nextInt(characters.length())));
		}
		return verifier.toString();
	}

	private static byte[] sha256(byte[] value) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(value);
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static String hex(byte[] value) {
		return HexFormat.of().formatHex(value);
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	static Map<String, String> query(String raw) {
		Map<String, String> values = new HashMap<>();
		if (raw != null) {
			for (String pair : raw.split("&")) {
				int equals = pair.indexOf('=');
				if (equals > 0) {
					values.put(URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
							URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
				}
			}
		}
		return values;
	}

	/**
	 * Obtains the page the web window shows on coming back.
	 *
	 * @param connected Whether connected.
	 * @return HTML.
	 */
	static String page(boolean connected) {
		String title = connected ? "Connected to AWS" : "AWS was not connected";
		String message = connected ? "You can go back to Office Assistant."
				: "Go back to Office Assistant, where it says what to do next.";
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
				""".formatted(title, title, message);
	}

}
