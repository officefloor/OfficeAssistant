package net.officefloor.assistant;

import java.net.URI;
import java.util.Optional;

import net.officefloor.build.deployer.AwsAccess;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.freetier.FreeTierClient;
import software.amazon.awssdk.services.freetier.FreeTierClientBuilder;
import software.amazon.awssdk.services.freetier.model.AccountPlanType;
import software.amazon.awssdk.services.pricingplanmanager.PricingPlanManagerClient;
import software.amazon.awssdk.services.pricingplanmanager.PricingPlanManagerClientBuilder;
import software.amazon.awssdk.services.pricingplanmanager.model.Status;
import software.amazon.awssdk.services.pricingplanmanager.model.SubscriptionSummary;

/**
 * Checks the person's AWS account can take the application, before anything
 * is deployed: that it is on AWS's Paid account plan, as CloudFront's Free plan
 * needs, and has room for another CloudFront Free plan. Each call only reads.
 * The plan is never upgraded here, as that accepts AWS's terms, which the
 * person agrees to themselves in AWS.
 *
 * @author Daniel Sagenschneider
 */
public class AwsAccount {

	/**
	 * Environment variable giving a stand in for AWS's account plan and pricing
	 * plan services. Only ever given by the end to end tests.
	 */
	public static final String ENDPOINT_VARIABLE = "OFFICEASSISTANT_AWS_ACCOUNT";

	/**
	 * Most CloudFront Free plans AWS allows in an account.
	 */
	public static final int MOST_FREE_PLANS = 3;

	/**
	 * Region of AWS's account plan and pricing plan services.
	 */
	private static final Region REGION = Region.US_EAST_1;

	/**
	 * Path of the stand in asked of the costs, so it tells them from the check
	 * before going live.
	 */
	static final String COSTS_PATH = "/costs";

	/**
	 * Obtains how the account the person connected is asked of its costs, for
	 * OfficeAssistant's own fixed steps, never the AI.
	 *
	 * @return {@link AwsAccess}, or <code>null</code> if not connected, or going
	 *         live is to AWS Emulator with no stand in for the account.
	 */
	static AwsAccess access() {
		String given = System.getenv(ENDPOINT_VARIABLE);
		boolean isStandIn = (given != null) && !given.isBlank();
		String emulator = System.getenv(GoingLive.EMULATOR_VARIABLE);
		AwsCredentialsProvider credentials = AwsConnection.get().credentials();
		if ((credentials == null) || (!isStandIn && (emulator != null) && !emulator.isBlank())) {
			return null;
		}
		return isStandIn ? access(credentials, URI.create(given.strip() + COSTS_PATH)) : AwsAccess.aws(credentials);
	}

	/**
	 * Obtains how a stand in for the account is asked.
	 */
	static AwsAccess access(AwsCredentialsProvider credentials, URI endpoint) {
		AwsAccess aws = AwsAccess.aws(credentials);
		return new AwsAccess() {

			@Override
			public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder,
					Region region) {
				return aws.configure(builder, region).endpointOverride(endpoint);
			}

			@Override
			public Optional<URI> getEndpoint() {
				return Optional.of(endpoint);
			}

			@Override
			public AwsCredentialsProvider getCredentials() {
				return credentials;
			}
		};
	}

	/**
	 * Checks the account.
	 *
	 * @param credentials Credentials of the person's session.
	 * @param endpoint    Stand in for AWS, or <code>null</code> for AWS.
	 * @return <code>null</code> when the account can take the application, or
	 *         is not known, else {@link Release#FREE_ACCOUNT_PLAN} or
	 *         {@link Release#NO_FREE_PLAN_LEFT}.
	 */
	public static String check(AwsCredentialsProvider credentials, URI endpoint) {
		if (credentials == null) {
			return null; // not known, so the deploy decides
		}

		// The Paid account plan, as CloudFront's Free plan needs
		FreeTierClientBuilder freeTier = FreeTierClient.builder().region(REGION).credentialsProvider(credentials);
		if (endpoint != null) {
			freeTier.endpointOverride(endpoint);
		}
		try (FreeTierClient client = freeTier.build()) {
			if (client.getAccountPlanState((request) -> {
			}).accountPlanType() == AccountPlanType.FREE) {
				return Release.FREE_ACCOUNT_PLAN;
			}
		} catch (SdkException ex) {
			System.err.println("The AWS account plan is not known: " + ex.getMessage());
		}

		// Room for another CloudFront Free plan
		PricingPlanManagerClientBuilder plans = PricingPlanManagerClient.builder().region(REGION)
				.credentialsProvider(credentials);
		if (endpoint != null) {
			plans.endpointOverride(endpoint);
		}
		try (PricingPlanManagerClient client = plans.build()) {
			int free = 0;
			for (SubscriptionSummary subscription : client.listSubscriptionsPaginator((request) -> {
			}).subscriptionSummaries()) {
				if ("CloudFront".equalsIgnoreCase(subscription.planFamily())
						&& "FREE".equalsIgnoreCase(subscription.planTier()) && (subscription.status() != Status.FAILED)) {
					free++;
				}
			}
			if (free >= MOST_FREE_PLANS) {
				return Release.NO_FREE_PLAN_LEFT;
			}
		} catch (SdkException ex) {
			System.err.println("The CloudFront plans of the AWS account are not known: " + ex.getMessage());
		}
		return null;
	}

	/**
	 * All access is static.
	 */
	private AwsAccount() {
	}

}
