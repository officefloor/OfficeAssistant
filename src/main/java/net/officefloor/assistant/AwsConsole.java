package net.officefloor.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.Credentials;
import tools.jackson.databind.json.JsonMapper;

/**
 * <p>
 * Signs in to the AWS console with a role, as AWS's federation does: the role
 * is taken with the person's sign in, and its session exchanged for an address
 * that signs in to the console.
 * <p>
 * The address holds a sign in, so it is never logged, and is given only to
 * the {@link ConsoleWindow}.
 *
 * @author Daniel Sagenschneider
 */
public class AwsConsole {

	/**
	 * AWS's federation endpoint.
	 */
	public static final URI FEDERATION = URI.create("https://signin.aws.amazon.com/federation");

	/**
	 * Name the console shows as having signed in.
	 */
	static final String ISSUER = "OfficeAssistant";

	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * Obtains the address signing in to the AWS console with the role.
	 *
	 * @param person      The person's sign in, which takes the role.
	 * @param role        ARN of the role.
	 * @param region      Region the console opens in.
	 * @param destination Page of the console to open.
	 * @param federation  Federation endpoint, {@link #FEDERATION} but in tests.
	 * @param stsEndpoint STS's endpoint, or <code>null</code> for AWS's own.
	 * @return Address signing in. Never logged.
	 * @throws IOException If fails to sign in.
	 */
	public static String signIn(AwsCredentialsProvider person, String role, Region region, String destination,
			URI federation, URI stsEndpoint) throws IOException {
		Credentials session;
		var builder = StsClient.builder().credentialsProvider(person).region(region)
				.httpClient(UrlConnectionHttpClient.create());
		if (stsEndpoint != null) {
			builder.endpointOverride(stsEndpoint);
		}
		try (StsClient sts = builder.build()) {
			session = sts.assumeRole((request) -> request.roleArn(role).roleSessionName(ISSUER).durationSeconds(3600))
					.credentials();
		} catch (RuntimeException ex) {
			throw new IOException("The read only role could not be taken", ex);
		}
		return signIn(session.accessKeyId(), session.secretAccessKey(), session.sessionToken(), destination,
				federation);
	}

	/**
	 * Exchanges a role's session for the address signing in to the console.
	 */
	static String signIn(String accessKeyId, String secretAccessKey, String sessionToken, String destination,
			URI federation) throws IOException {
		String session = mapper.writeValueAsString(
				Map.of("sessionId", accessKeyId, "sessionKey", secretAccessKey, "sessionToken", sessionToken));
		URI tokenAddress = URI.create(federation + "?Action=getSigninToken&Session=" + encode(session));
		HttpURLConnection connection = (HttpURLConnection) tokenAddress.toURL().openConnection();
		connection.setConnectTimeout(10_000);
		connection.setReadTimeout(30_000);
		String token;
		try {
			if (connection.getResponseCode() != 200) {
				throw new IOException("AWS's federation answered " + connection.getResponseCode());
			}
			try (InputStream answer = connection.getInputStream()) {
				token = mapper.readTree(answer.readAllBytes()).path("SigninToken").asString("");
			}
		} finally {
			connection.disconnect();
		}
		if (token.isBlank()) {
			throw new IOException("AWS's federation gave no sign in");
		}
		return federation + "?Action=login&Issuer=" + encode(ISSUER) + "&Destination=" + encode(destination)
				+ "&SigninToken=" + encode(token);
	}

	/**
	 * Obtains the console page of a stack.
	 *
	 * @param region Region of the stack.
	 * @param stack  Name of the stack.
	 * @return Address of its page, showing its events.
	 */
	public static String stackPage(String region, String stack) {
		return "https://" + region + ".console.aws.amazon.com/cloudformation/home?region=" + region
				+ "#/stacks?filteringText=" + encode(stack) + "&filteringStatus=active&viewNested=true";
	}

	/**
	 * Obtains the console's page of a release pipeline's runs.
	 *
	 * @param region   Region.
	 * @param pipeline Name of the pipeline.
	 * @return Address of the page.
	 */
	public static String pipelinePage(String region, String pipeline) {
		return "https://" + region + ".console.aws.amazon.com/codesuite/codepipeline/pipelines/" + encode(pipeline)
				+ "/executions?region=" + region;
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

}
