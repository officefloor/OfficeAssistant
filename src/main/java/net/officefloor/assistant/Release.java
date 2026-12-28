package net.officefloor.assistant;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.stream.Stream;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * <p>
 * The release run: tests, clean code, then security, each asked of the AI with
 * a fixed instruction, then judged by OfficeAssistant itself, from Git, from
 * files it knows and from OfficeBuild's <code>check</code>, never from the
 * AI's words.
 * <p>
 * Only the release reaches {@link Git#MAIN}. The tests are written on the
 * change's branch, against the prototype the person is happy with. The change
 * is then made again cleanly on its release branch, started from where the
 * change left {@link Git#MAIN}, and checked for security there. So the
 * prototype's churn stays on the change's branch, which is never merged.
 * <p>
 * Each stage that passes is committed by itself, with a trailer naming it, so
 * the stage reached is read from Git, and a restart carries on from it. A stage
 * still failing after three tries goes back: the release branch and the tests
 * stage's commit are removed, so the prototype is as it was.
 * <p>
 * A turn failing for what is not the change's, the AI signed out, its account
 * not paying, or its provider busy, pauses the run, keeping its work, so the
 * person corrects it and carries on without paying for the stages again. The
 * person may also cancel, going back.
 * <p>
 * The run is OfficeAssistant's, in an AI session of its own, so a page closing
 * or reloading never ends it.
 *
 * @author Daniel Sagenschneider
 */
public class Release {

	/**
	 * Stage of the release.
	 */
	public enum Stage {

		/**
		 * Writing the tests, on the change's branch.
		 */
		TESTS,

		/**
		 * Making the change again cleanly, on the release branch.
		 */
		CLEAN_CODE,

		/**
		 * Final review, on the release branch: the person tries the change made
		 * again cleanly, asks for fixes, each checked, then says it looks good.
		 * It comes before the security stage, so the attack, which uses much of
		 * the person's AI allowance, is made only once, on what the person
		 * approved.
		 */
		REVIEW,

		/**
		 * Checking the security, on the release branch.
		 */
		SECURITY,

		/**
		 * Going live, on the release branch: deployed to AWS, then merged to
		 * {@link Git#MAIN} and pushed to where the code is kept. Waits first for
		 * the person to connect to AWS, and the first time to choose the Region.
		 */
		GOING_LIVE,

		/**
		 * Every stage passed, so the change is live.
		 */
		READY;

		/**
		 * Obtains the name, as in the trailer and to the page.
		 *
		 * @return Name, such as <code>clean_code</code>.
		 */
		public String id() {
			return this.name().toLowerCase(Locale.ROOT);
		}

		/**
		 * Obtains the stage of a name.
		 *
		 * @param id Name, such as <code>clean_code</code>.
		 * @return {@link Stage}, or <code>null</code> if none of the name.
		 */
		public static Stage of(String id) {
			for (Stage stage : values()) {
				if (stage.id().equals(id)) {
					return stage;
				}
			}
			return null;
		}
	}

	/**
	 * Outcome of the run.
	 */
	public enum Outcome {

		/**
		 * No run is known.
		 */
		NONE,

		/**
		 * Running.
		 */
		RUNNING,

		/**
		 * Waiting in final review for the person, as the change is made again
		 * cleanly.
		 */
		READY,

		/**
		 * Security passed, so the change waits for the person to connect to AWS,
		 * and the first time to choose the Region, before it goes live.
		 */
		NEEDS_AWS,

		/**
		 * Every stage passed, so the change went live.
		 */
		LIVE,

		/**
		 * A stage still failed, so the change went back to prototyping.
		 */
		WENT_BACK,

		/**
		 * Paused, as a turn failed for what is not the change's, with the work so
		 * far kept until the person carries on or cancels.
		 */
		PAUSED,

		/**
		 * The person cancelled, and the change is going back to prototyping.
		 */
		CANCELLING,

		/**
		 * The person cancelled, so the change went back to prototyping.
		 */
		CANCELLED
	}

	/**
	 * Why a run could not be started, or that it was.
	 */
	public enum Status {

		/**
		 * The run started.
		 */
		STARTED,

		/**
		 * The change is not being prototyped, so there is nothing to release.
		 */
		NOT_PROTOTYPING,

		/**
		 * The change is already being released.
		 */
		ALREADY_RELEASING,

		/**
		 * The run is cancelling.
		 */
		CANCELLING,

		/**
		 * The change is not being released, so there is nothing to cancel.
		 */
		NOT_RELEASING,

		/**
		 * The prototype's change is large, so the person is warned before the run
		 * starts, and may go on.
		 */
		LARGE_CHANGE,

		/**
		 * Another change is being released, from this computer or another, as it
		 * holds the release branch. The person is asked whether to release this
		 * one in its place, which then starts it as {@link Held} says.
		 */
		RELEASE_HELD,

		/**
		 * Another change's release is deploying, so it is not taken over, and
		 * the person presses Release again once it ends.
		 */
		RELEASE_DEPLOYING,

		/**
		 * The release branch kept in AWS could not be read, so whether another
		 * change is being released is not known, and nothing is started.
		 */
		RELEASE_NOT_READ,

		/**
		 * Final review has nothing to check, as no code changed since it was last
		 * checked.
		 */
		UNCHANGED,

		/**
		 * A fix of final review is not yet checked, so the release can not carry
		 * on.
		 */
		NOT_REVIEWED,

		/**
		 * {@link Git#MAIN} is still being joined with the change, so the person
		 * tries it first.
		 */
		JOINING,

		/**
		 * What went live is being taken in, so the release starts once it is.
		 */
		SYNCING,

		/**
		 * The person connects to AWS first, so what is live is read from AWS
		 * itself, and the latest code kept there taken in before releasing.
		 * AWS's sign in is opened.
		 */
		NOT_CONNECTED,

		/**
		 * Git could not read the project.
		 */
		FAILED
	}

	/**
	 * What final review shows of the release.
	 *
	 * @param summary    What the change does, from {@link #RELEASE_FILE}, or
	 *                   <code>null</code>.
	 * @param testsAdded Files in <code>tests</code> the release added or changed.
	 * @param noTests    Why no test was needed, from {@link #TESTS_FILE}, or
	 *                   <code>null</code>.
	 * @param coverage   How much of the change the tests ran, from
	 *                   {@link #QUALITY_FILE}, or <code>null</code>.
	 * @param fixLines   Lines final review's fixes change in all.
	 * @param fixLimit   Most lines the fixes may change.
	 */
	public record Review(String summary, int testsAdded, String noTests, Map<String, Object> coverage, long fixLines,
			long fixLimit) {
	}

	/**
	 * Size of the prototype's change.
	 *
	 * @param lines  Lines the prototype adds and removes, leaving out its tests,
	 *               seed data, the history of changes and lock files.
	 * @param warnAt Lines from which the change is warned of as large.
	 */
	public record Size(long lines, long warnAt) {

		/**
		 * Indicates whether the change is large, so is warned of.
		 *
		 * @return <code>true</code> when large.
		 */
		public boolean isLarge() {
			return this.lines >= this.warnAt;
		}
	}

	/**
	 * The stage reached, as read from Git.
	 *
	 * @param id    Identifier of the change.
	 * @param stage {@link Stage} to carry on from.
	 */
	public record Reached(String id, Stage stage) {
	}

	/**
	 * Where a paused run carries on, kept in {@link #PAUSE_FILE}, so a pause
	 * outlives OfficeAssistant.
	 *
	 * @param stage   {@link Stage} paused.
	 * @param attempt Try of the stage paused, which is tried again, as it is not
	 *                counted.
	 * @param failed  Status the try before it failed with, or <code>null</code>.
	 * @param reason  The AI's fixed reason the run paused.
	 */
	public record Paused(Stage stage, int attempt, String failed, String reason) {
	}

	/**
	 * Outcome of a turn of the AI.
	 *
	 * @param reason The AI's fixed reason the turn failed, or <code>null</code>
	 *               once done.
	 * @param said   What the AI last said, or <code>null</code>.
	 */
	public record Turn(String reason, String said) {
	}

	/**
	 * What the page is told of the run.
	 *
	 * @param run     Number of the run, so the page sees each once.
	 * @param stage   {@link Stage} in lower case, or <code>null</code> when no
	 *                run is known.
	 * @param attempt Try of the stage, from 1, or 0 when not running.
	 * @param outcome {@link Outcome} in lower case.
	 * @param status  Fixed status of the stage's last try, or of the stage that
	 *                went back, or <code>null</code>.
	 * @param message What the AI last said, or <code>null</code>.
	 * @param doing   While running, what is being done: the OfficeBuild tool
	 *                the AI started, such as <code>build</code>,
	 *                {@link #CHECKING} while OfficeAssistant checks what the AI
	 *                did, {@link #STARTING} while it starts the application to
	 *                be attacked, or <code>null</code> while the AI works
	 *                otherwise.
	 * @param said    All the AI said in the latest run, in order, so the page
	 *                shows each in the conversation as it is said.
	 * @param seconds While running, the seconds this try has taken, so the page
	 *                shows it is moving on.
	 * @param parts   While deploying, how many of the parts AWS is making are
	 *                made, or <code>null</code>.
	 * @param advising Whether the AI is answering the person's Get Advice.
	 * @param stageSeconds While running, the seconds the stage has taken in this
	 *                run, all its tries together, so the page's bar never goes
	 *                back for a new try.
	 * @param runSeconds While running, the seconds this run has taken.
	 * @param waiting What Release waits for before it may be pressed:
	 *                {@link #TAKING_IN} while what went live is taken into the
	 *                prototype, {@link ReleaseLogic#REMOVING_FROM_AWS} while the
	 *                application is removed from AWS, or <code>null</code>.
	 * @param deploying While AWS sets up the application, how many of its parts
	 *                are made, or <code>null</code>.
	 */
	public record View(long run, String stage, int attempt, String outcome, String status, String message,
			String doing, List<String> said, long seconds, Parts parts, boolean advising, long stageSeconds,
			long runSeconds, String waiting, Parts deploying) {

		/**
		 * Instantiate, with Release waiting for nothing.
		 *
		 * @param run          Number of the run.
		 * @param stage        {@link Stage} in lower case, or <code>null</code>.
		 * @param attempt      Try of the stage.
		 * @param outcome      {@link Outcome} in lower case.
		 * @param status       Fixed status, or <code>null</code>.
		 * @param message      What the AI last said, or <code>null</code>.
		 * @param doing        What is being done, or <code>null</code>.
		 * @param said         All the AI said in the latest run.
		 * @param seconds      Seconds this try has taken.
		 * @param parts        {@link Parts} being made, or <code>null</code>.
		 * @param advising     Whether the AI is answering the person's Get Advice.
		 * @param stageSeconds Seconds the stage has taken in this run.
		 * @param runSeconds   Seconds this run has taken.
		 */
		public View(long run, String stage, int attempt, String outcome, String status, String message,
				String doing, List<String> said, long seconds, Parts parts, boolean advising, long stageSeconds,
				long runSeconds) {
			this(run, stage, attempt, outcome, status, message, doing, said, seconds, parts, advising, stageSeconds,
					runSeconds, null, null);
		}

		/**
		 * Obtains this {@link View}, with what Release waits for.
		 *
		 * @param why What Release waits for, or <code>null</code>.
		 * @return {@link View}.
		 */
		public View waitingFor(String why) {
			return new View(this.run, this.stage, this.attempt, this.outcome, this.status, this.message, this.doing,
					this.said, this.seconds, this.parts, this.advising, this.stageSeconds, this.runSeconds, why,
					this.deploying);
		}

		/**
		 * Instantiate, with no times of the stage and run.
		 *
		 * @param run      Number of the run.
		 * @param stage    {@link Stage} in lower case, or <code>null</code>.
		 * @param attempt  Try of the stage.
		 * @param outcome  {@link Outcome} in lower case.
		 * @param status   Fixed status, or <code>null</code>.
		 * @param message  What the AI last said, or <code>null</code>.
		 * @param doing    What is being done, or <code>null</code>.
		 * @param said     All the AI said in the latest run.
		 * @param seconds  Seconds this try has taken.
		 * @param parts    {@link Parts} being made, or <code>null</code>.
		 * @param advising Whether the AI is answering the person's Get Advice.
		 */
		public View(long run, String stage, int attempt, String outcome, String status, String message,
				String doing, List<String> said, long seconds, Parts parts, boolean advising) {
			this(run, stage, attempt, outcome, status, message, doing, said, seconds, parts, advising, 0, 0);
		}

		/**
		 * Instantiate, not advising.
		 *
		 * @param run     Number of the run.
		 * @param stage   {@link Stage} in lower case, or <code>null</code>.
		 * @param attempt Try of the stage.
		 * @param outcome {@link Outcome} in lower case.
		 * @param status  Fixed status, or <code>null</code>.
		 * @param message What the AI last said, or <code>null</code>.
		 * @param doing   What is being done, or <code>null</code>.
		 * @param said    All the AI said in the latest run.
		 * @param seconds Seconds this try has taken.
		 * @param parts   {@link Parts} being made, or <code>null</code>.
		 */
		public View(long run, String stage, int attempt, String outcome, String status, String message,
				String doing, List<String> said, long seconds, Parts parts) {
			this(run, stage, attempt, outcome, status, message, doing, said, seconds, parts, false);
		}

		/**
		 * Instantiate, with no parts being made.
		 *
		 * @param run     Number of the run.
		 * @param stage   {@link Stage} in lower case, or <code>null</code>.
		 * @param attempt Try of the stage.
		 * @param outcome {@link Outcome} in lower case.
		 * @param status  Fixed status, or <code>null</code>.
		 * @param message What the AI last said, or <code>null</code>.
		 * @param doing   What is being done, or <code>null</code>.
		 * @param said    All the AI said in the latest run.
		 * @param seconds Seconds this try has taken.
		 */
		public View(long run, String stage, int attempt, String outcome, String status, String message,
				String doing, List<String> said, long seconds) {
			this(run, stage, attempt, outcome, status, message, doing, said, seconds, null);
		}

		/**
		 * Instantiate, when not running.
		 *
		 * @param run     Number of the run.
		 * @param stage   {@link Stage} in lower case, or <code>null</code>.
		 * @param attempt Try of the stage.
		 * @param outcome {@link Outcome} in lower case.
		 * @param status  Fixed status, or <code>null</code>.
		 * @param message What the AI last said, or <code>null</code>.
		 */
		public View(long run, String stage, int attempt, String outcome, String status, String message) {
			this(run, stage, attempt, outcome, status, message, null, List.of(), 0, null);
		}
	}

	/**
	 * How many of the parts AWS is making, for a step of deploying, are made.
	 *
	 * @param done Parts made.
	 * @param of   Parts to make.
	 */
	public record Parts(int done, int of) {
	}

	/**
	 * Told how many of the parts AWS is making are made, so the page shows it
	 * is moving on.
	 */
	public interface Made {

		/**
		 * Told how many of the parts are made.
		 *
		 * @param done Parts made.
		 * @param of   Parts to make.
		 */
		void parts(int done, int of);
	}

	/**
	 * What is being done while OfficeAssistant checks what the AI did.
	 */
	public static final String CHECKING = "checking";

	/**
	 * What is being done while OfficeAssistant checks again, as its check
	 * failed, in case a test only hiccupped.
	 */
	public static final String CHECKING_AGAIN = "checking_again";

	/**
	 * What is being done while OfficeAssistant starts the application, so the AI
	 * attacks it running.
	 */
	public static final String STARTING = "starting";

	/**
	 * What is being done while OfficeAssistant deploys the application to AWS.
	 */
	public static final String DEPLOYING = "deploying";

	/**
	 * What is being done while OfficeAssistant keeps the code where it is kept.
	 */
	public static final String KEEPING_CODE = "keeping_code";

	/**
	 * Status of going live while not connected to AWS.
	 */
	public static final String NOT_CONNECTED = "not_connected";

	/**
	 * Status of going live before the person chose the Region.
	 */
	public static final String NO_REGION = "no_region";

	/**
	 * Status of going live when the AWS account is on AWS's Free account plan,
	 * so CloudFront's Free plan would be refused. The person upgrades it to the
	 * Paid plan in AWS, then carries on.
	 */
	public static final String FREE_ACCOUNT_PLAN = "free_account_plan";

	/**
	 * Status of going live when the AWS account already has the most CloudFront
	 * Free plans AWS allows.
	 */
	public static final String NO_FREE_PLAN_LEFT = "no_free_plan_left";

	/**
	 * What is being done while OfficeAssistant checks the AWS account can take
	 * the application.
	 */
	public static final String CHECKING_ACCOUNT = "checking_account";

	/**
	 * What is being done while OfficeAssistant reads which secrets of services
	 * outside AWS are already in the person's account.
	 */
	public static final String CHECKING_SECRETS = "checking_secrets";

	/**
	 * What is being done while OfficeAssistant reads the domain the application
	 * is published at.
	 */
	public static final String CHECKING_DOMAIN = "checking_domain";

	/**
	 * Reason going live pauses at the first release, for the person to choose
	 * the domain the application is published at, before any plug in is set up,
	 * as a plug in such as Google's sign in names the address.
	 */
	public static final String DOMAIN_NEEDED = "domain_needed";

	/**
	 * Reason going live pauses once at the first release, for the person to set
	 * the running budget of their AWS account, or carry on without one.
	 */
	public static final String BUDGET_NEEDED = "budget_needed";

	/**
	 * Why going live is paused: the person changed where the application is
	 * found, and a service outside AWS, such as Google's sign in, is given its
	 * address, so the AI guides them through giving it the new one.
	 */
	public static final String ADDRESS_CHANGED = "address_changed";

	/**
	 * Choice keeping where the live application is found, once asked again.
	 */
	public static final String KEEP_DOMAIN = "keep";

	/**
	 * The domain is kept, or AWS's own address chosen.
	 */
	public static final String DOMAIN_READY = "ready";

	/**
	 * AWS's own address, from CloudFront, is chosen.
	 */
	public static final String DOMAIN_CLOUDFRONT = "cloudfront";

	/**
	 * No domain was ever chosen.
	 */
	public static final String DOMAIN_NOT_CHOSEN = "not_chosen";

	/**
	 * A domain to buy through Route 53 is not bought yet.
	 */
	public static final String DOMAIN_NOT_BOUGHT = "not_bought";

	/**
	 * A domain the person brings waits for its name servers to be set where it
	 * was bought.
	 */
	public static final String DOMAIN_NAME_SERVERS = "name_servers";

	/**
	 * Reason going live pauses, as a service outside AWS, such as Google's sign
	 * in, needs setting up, so its secret is given straight to AWS.
	 */
	public static final String SECRETS_NEEDED = "secrets_needed";

	/**
	 * A secret the person gave is saved in AWS.
	 */
	public static final String SAVED = "saved";

	/**
	 * What the person gave is not valid, as its message says.
	 */
	public static final String NOT_VALID = "not_valid";

	/**
	 * File keeping which secrets going live needs, by name only, never a value.
	 */
	public static final String SECRETS_FILE = "secrets.json";

	/**
	 * What is being done while OfficeAssistant reads from AWS what is live, as
	 * the release starts.
	 */
	public static final String READING_LIVE = "reading_live";

	/**
	 * Status of going live when deploying failed.
	 */
	public static final String DEPLOY_FAILED = "deploy_failed";

	/**
	 * Status of going live when keeping the code failed.
	 */
	public static final String PUSH_FAILED = "push_failed";

	/**
	 * {@link Live.Answer} once deployed.
	 */
	public static final String DEPLOYED = "deployed";

	/**
	 * {@link Live.Answer} once the code is kept.
	 */
	public static final String PUSHED = "pushed";

	/**
	 * A branch deleted from where the code is kept, or not there.
	 */
	public static final String DELETED = "deleted";

	/**
	 * Going live waits, as a newer OfficeAssistant set up the release pipeline,
	 * so this one must be updated first.
	 */
	public static final String OPERATIONS_NEWER = "operations_newer";

	/**
	 * No operations stack.
	 */
	public static final String OPERATIONS_NONE = "none";

	/**
	 * The operations stack is as this OfficeAssistant makes it.
	 */
	public static final String OPERATIONS_CURRENT = "current";

	/**
	 * The operations stack was made by an older OfficeAssistant, so is upgraded.
	 */
	public static final String OPERATIONS_OLDER = "older";

	/**
	 * The release pipeline is set up.
	 */
	public static final String SET_UP = "set_up";

	/**
	 * The release pipeline could not be set up, so going live waits while the AI
	 * looks into why with the person, who changes what is needed in AWS, then
	 * tries again.
	 */
	public static final String SET_UP_FAILED = "set_up_failed";

	/**
	 * The release pipeline has no build image for the platform's version.
	 */
	public static final String IMAGE_NOT_FOUND = "image_not_found";

	/**
	 * No run of the commit yet.
	 */
	public static final String RUN_NONE = "none";

	/**
	 * The run is under way.
	 */
	public static final String RUN_RUNNING = "running";

	/**
	 * The run deployed the commit.
	 */
	public static final String RUN_SUCCEEDED = "succeeded";

	/**
	 * The pipeline's action checking the build image's version.
	 */
	public static final String ACTION_CHECK_VERSION = "CheckVersion";

	/**
	 * The pipeline's action deploying.
	 */
	public static final String ACTION_DEPLOY = "Deploy";

	/**
	 * Fetched from where the code is kept.
	 */
	public static final String FETCHED = "fetched";

	/**
	 * Nothing kept yet.
	 */
	public static final String NOT_FOUND = "not_found";

	/**
	 * No operations stack, so no code kept.
	 */
	public static final String NOT_SET_UP = "not_set_up";

	/**
	 * Where {@link Git#MAIN}, as kept in the person's AWS account, is fetched to.
	 */
	public static final String KEPT_MAIN = "refs/remotes/codecommit/main";

	/**
	 * Where the release branch, as kept in the person's AWS account, is
	 * fetched to, so whichever change holds it is known.
	 */
	public static final String KEPT_RELEASE = "refs/remotes/codecommit/" + Change.RELEASE_BRANCH;

	/**
	 * {@link Live.Answer} when the branch kept has what this has not, such as
	 * once another change's release took the release branch.
	 */
	public static final String PUSH_REJECTED = "push_rejected";

	/**
	 * {@link Live.Answer} when there is no longer anywhere the code is kept,
	 * as it was deleted in AWS, so it is made again from this computer.
	 */
	public static final String CODE_GONE = "code_gone";

	/**
	 * Status of a release that went back, as another change's release took the
	 * release branch, as the person chose there.
	 */
	public static final String RELEASE_TAKEN = "release_taken";

	/**
	 * {@link Git#MAIN} kept in the person's AWS account moved on in a way that
	 * could not be taken into the change.
	 */
	public static final String MAIN_CONFLICT = "main_conflict";

	/**
	 * {@link Git#MAIN} moved on in a way that could not be joined with the
	 * change by itself, so the release goes back, with the merge left open for
	 * the AI to join, and the person tries it before releasing again.
	 */
	public static final String JOINING_MAIN = "joining_main";

	/**
	 * Setting up the release pipeline in the person's AWS account.
	 */
	public static final String SETTING_UP = "setting_up";

	/**
	 * What is being done while the AI looks into why the release pipeline could
	 * not be set up, and the {@link Live#investigate(Path)} answer once the AWS
	 * console window is open for it.
	 */
	public static final String INVESTIGATING = "investigating";

	/**
	 * The {@link Live#investigate(Path)} answer when the AWS console window could
	 * not be opened, so the AI works from the failure alone.
	 */
	public static final String NOT_INVESTIGATING = "not_investigating";

	/**
	 * What is being done while the AI guides the person at a pause that needs
	 * them in AWS.
	 */
	public static final String GUIDING = "guiding";

	/**
	 * What is being done while the AI looks into why a push or deploy failed.
	 */
	public static final String LOOKING_INTO = "looking_into";

	/**
	 * Pause: the AI found something in the person's AWS account stopped the push
	 * or deploy, which they change, then Try again, not counting a try.
	 */
	public static final String IN_AWS = "in_aws";

	/**
	 * The AI's reason: a fault in the change, so it goes back at once.
	 */
	public static final String IN_CHANGE = "in_change";

	/**
	 * The AI's reason: trying again may work, such as AWS being busy.
	 */
	public static final String HICCUP = "hiccup";

	/**
	 * File in {@link #WORK_FOLDER} where the AI writes why a push or deploy
	 * failed, as <code>{"reason":"in_aws"}</code>.
	 */
	public static final String GOING_LIVE_FILE = "going-live.json";

	/**
	 * Waiting for the release pipeline to start.
	 */
	public static final String DEPLOY_STARTING = "deploy_starting";

	/**
	 * The release pipeline checks the build image's version.
	 */
	public static final String DEPLOY_VERSION = "deploy_version";

	/**
	 * The release pipeline deploys the application.
	 */
	public static final String DEPLOY_APPLICATION = "deploy_application";

	/**
	 * Value of {@link #TRAILER} on the commit choosing the Region.
	 */
	static final String REGION = "region";

	/**
	 * No first administrator is needed.
	 */
	public static final String NOT_NEEDED = "not_needed";

	/**
	 * The first administrator was added.
	 */
	public static final String ADDED = "added";

	/**
	 * No one is signed in to the live application in the web window, to make
	 * an administrator.
	 */
	public static final String NOT_SIGNED_IN = "not_signed_in";

	/**
	 * The live application has no such way of making an administrator.
	 */
	public static final String NO_SUCH_WAY = "no_such_way";

	/**
	 * The web window was opened for the person to sign in.
	 */
	public static final String OPENED = "opened";

	/**
	 * File keeping what is live, committed in the project, so whoever has the
	 * project, on any computer, knows it without AWS: where the application is
	 * live, once known, and the migrations applied to its database that is
	 * live, such as
	 * <code>{"version":1,"address":"https://...","applied":[{"version":"1","script":"V1__create_product.sql","checksum":7}]}</code>.
	 * Written on {@link Git#MAIN} by going live, and as a release that applied
	 * migrations is let go, never by the AI. It serves prototyping only: a
	 * release reads what is live from AWS itself.
	 */
	public static final String LIVE_FILE = "live.json";

	/**
	 * File on {@link Git#MAIN} saying where the code is kept and the release
	 * pipeline that runs from it, committed once the pipeline is made, so a
	 * project with it has its code kept in AWS.
	 */
	public static final String PIPELINE_FILE = "pipeline.json";

	/**
	 * File keeping whether the live application's first administrator is still
	 * to be added, in {@link #WORK_FOLDER}, as it is of this computer's deploy.
	 */
	public static final String ADMINISTRATOR_FILE = "administrator.json";

	/**
	 * Takes the application live, on AWS, without the AI.
	 */
	public interface Live {

		/**
		 * What a step of going live answered.
		 *
		 * @param status  {@link #DEPLOYED}, {@link #PUSHED},
		 *                {@link #NOT_CONNECTED}, or another failure.
		 * @param address Where the application is, once deployed, or
		 *                <code>null</code>.
		 * @param isAdministratorNeeded Whether, once deployed, the application has
		 *                              sign in and no administrator, so the person
		 *                              is asked for one.
		 */
		record Answer(String status, String address, boolean isAdministratorNeeded) {

			/**
			 * Instantiate, with no administrator needed.
			 *
			 * @param status  Status.
			 * @param address Address, or <code>null</code>.
			 */
			public Answer(String status, String address) {
				this(status, address, false);
			}
		}

		/**
		 * Indicates whether the person is connected to AWS.
		 *
		 * @return <code>true</code> if connected.
		 */
		boolean isConnected();

		/**
		 * Indicates whether known to be connected to AWS, never waiting for AWS to
		 * answer, as the page asks often.
		 *
		 * @return <code>true</code> if known to be connected.
		 */
		default boolean isKnownConnected() {
			return this.isConnected();
		}

		/**
		 * A secret or file of a service outside AWS the application needs, such
		 * as Google's client secret, not yet in the person's AWS account.
		 *
		 * @param component   Component needing it, such as <code>google</code>.
		 * @param id          Id of the need.
		 * @param kind        <code>secret</code>, typed, or <code>file</code>,
		 *                    given.
		 * @param description What it is, in plain words.
		 */
		record Need(String component, String id, String kind, String description) {
		}

		/**
		 * Which secrets of services outside AWS are missing from AWS.
		 *
		 * @param status  {@link Release#READ}, {@link Release#NOT_CONNECTED} or
		 *                {@link Release#FAILED}.
		 * @param missing Each {@link Need} missing.
		 */
		record Secrets(String status, List<Need> missing) {
		}

		/**
		 * Reads which secrets of services outside AWS are missing from the
		 * person's AWS account, never reading a value. By default none are.
		 *
		 * @param folder Folder of the project.
		 * @return {@link Secrets}.
		 */
		default Secrets secrets(Path folder) {
			return new Secrets(Release.READ, List.of());
		}

		/**
		 * Finds the services outside AWS given the application's address, such as
		 * Google's sign in, so are told it once it changes.
		 *
		 * @param folder  Folder of the project.
		 * @param address Address, such as <code>https://bloom-shop.com</code>.
		 * @return Name of each component whose service is given it.
		 */
		default List<String> servicesGiven(Path folder, String address) {
			return List.of();
		}

		/**
		 * What saving a secret answered.
		 *
		 * @param status  {@link Release#SAVED}, {@link Release#NOT_VALID},
		 *                {@link Release#NOT_CONNECTED} or {@link Release#FAILED}.
		 * @param message Why it is not valid, in plain words, never quoting what
		 *                was given, else <code>null</code>.
		 */
		record Saved(String status, String message) {
		}

		/**
		 * Saves a secret, or file, the person gave straight to their AWS account,
		 * never through the AI.
		 *
		 * @param folder    Folder of the project.
		 * @param component Component needing it.
		 * @param need      Id of the need.
		 * @param secret    Secret typed, or <code>null</code> for a file.
		 * @param file      File given, or <code>null</code> for a secret.
		 * @return {@link Saved}.
		 */
		default Saved provideSecret(Path folder, String component, String need, String secret, Path file) {
			return new Saved(Release.FAILED, null);
		}

		/**
		 * The domain the application is published at.
		 *
		 * @param status      {@link Release#DOMAIN_READY},
		 *                    {@link Release#DOMAIN_CLOUDFRONT},
		 *                    {@link Release#DOMAIN_NOT_CHOSEN},
		 *                    {@link Release#DOMAIN_NOT_BOUGHT},
		 *                    {@link Release#DOMAIN_NAME_SERVERS},
		 *                    {@link Release#NOT_VALID},
		 *                    {@link Release#NOT_CONNECTED} or
		 *                    {@link Release#FAILED}.
		 * @param domain      Domain, or <code>null</code>.
		 * @param address     Address it is published at, once ready, else
		 *                    <code>null</code>.
		 * @param nameServers Name servers to set where it was bought, for
		 *                    {@link Release#DOMAIN_NAME_SERVERS}, else none.
		 */
		record Domain(String status, String domain, String address, List<String> nameServers) {
		}

		/**
		 * Reads or chooses the domain the application is published at, kept with
		 * the code. By default AWS's own address is kept.
		 *
		 * @param folder Folder of the project.
		 * @param domain Domain to choose, <code>none</code> for AWS's own
		 *               address, or <code>null</code> to read the one kept.
		 * @param bring  Whether the person brings the domain, bought elsewhere.
		 * @return {@link Domain}.
		 */
		default Domain domain(Path folder, String domain, boolean bring) {
			return new Domain(Release.DOMAIN_CLOUDFRONT, null, null, List.of());
		}

		/**
		 * Shows the person where to buy a domain, Route 53's registration, in the
		 * AWS window.
		 *
		 * @param domain Domain to buy.
		 */
		default void showDomainPurchase(String domain) {
			// Nothing to show
		}

		/**
		 * Opens AWS's sign in for the person, where they sign in, or make an
		 * account, so going live carries on once connected. Nothing is opened
		 * again while the sign in is open.
		 */
		default void connect() {
			// Nothing to open
		}

		/**
		 * Indicates whether the Region is chosen.
		 *
		 * @param git {@link Git} of the project.
		 * @return <code>true</code> if chosen.
		 * @throws Git.GitException If Git fails.
		 */
		default boolean isRegionChosen(Git git) throws Git.GitException {
			return Release.isRegionChosen(git);
		}

		/**
		 * Checks the AWS account can take the application, before anything is
		 * deployed, so the person is told at once what to do in AWS.
		 *
		 * @return <code>null</code> when it can, or is not known, else
		 *         {@link Release#FREE_ACCOUNT_PLAN} or
		 *         {@link Release#NO_FREE_PLAN_LEFT}.
		 */
		default String checkAccount() {
			return null;
		}

		/**
		 * Indicates whether the AWS account is known to have no running budget, so
		 * the person is asked for it.
		 *
		 * @return <code>true</code> if known to have none. Never of an account from
		 *         AWS's new sign up, whose costs are on AWS's Billing page.
		 */
		default boolean isBudgetNeeded() {
			return false;
		}

		/**
		 * Shows the person where in AWS to change what the account check found:
		 * Billing in the AWS window, as only the account's root user may change
		 * its plan, else CloudFront in the web window, as their administrator.
		 *
		 * @param account {@link Release#FREE_ACCOUNT_PLAN} or
		 *                {@link Release#NO_FREE_PLAN_LEFT}.
		 */
		default void showAccount(String account) {
			// Nothing to show
		}

		/**
		 * The application's operations stack, which holds where the code is kept
		 * and the release pipeline that deploys it.
		 *
		 * @param status {@link #OPERATIONS_NONE}, {@link #OPERATIONS_CURRENT},
		 *               {@link #OPERATIONS_OLDER} or {@link #OPERATIONS_NEWER}, else
		 *               {@link #NOT_CONNECTED} or {@link #FAILED} when not read.
		 * @param failure Why not read, as AWS says, when {@link #FAILED}, else
		 *                <code>null</code>.
		 */
		record Operations(String status, Pipeline pipeline, String failure) {

			/**
			 * Instantiate, with the pipeline not known.
			 *
			 * @param status Status.
			 */
			public Operations(String status) {
				this(status, null, null);
			}

			/**
			 * Instantiate, read.
			 *
			 * @param status   Status.
			 * @param pipeline {@link Pipeline}, else <code>null</code> if not known.
			 */
			public Operations(String status, Pipeline pipeline) {
				this(status, pipeline, null);
			}
		}

		/**
		 * Where the code is kept and the release pipeline that runs from it, as
		 * kept in {@link Release#PIPELINE_FILE} on {@link Git#MAIN}.
		 *
		 * @param region     Region of the code and the pipeline.
		 * @param repository Name of the code's CodeCommit repository.
		 * @param version    Version of the operations stack made.
		 */
		record Pipeline(String region, String repository, int version) {
		}

		/**
		 * Reads the application's operations stack, with the person's full sign
		 * in, and once it is made readies the narrow sign in OfficeAssistant uses
		 * day to day.
		 *
		 * @param folder Folder of the project.
		 * @return {@link Operations}.
		 */
		Operations operations(Path folder);

		/**
		 * How setting up went.
		 *
		 * @param status  {@link #SET_UP}, {@link #NOT_CONNECTED},
		 *                {@link #OPERATIONS_NEWER} or {@link #SET_UP_FAILED}.
		 * @param failure Why it failed, as AWS says, for the AI only, or
		 *                <code>null</code>.
		 */
		record SetUp(String status, String failure, Pipeline pipeline) {

			/**
			 * Instantiate, with the pipeline not known.
			 *
			 * @param status  Status.
			 * @param failure Why it failed, or <code>null</code>.
			 */
			public SetUp(String status, String failure) {
				this(status, failure, null);
			}
		}

		/**
		 * Makes the application's operations stack, or upgrades an older one, with
		 * the person's full sign in, once the person approves it.
		 *
		 * @param folder Folder of the project.
		 * @param made   Told how many of the parts AWS is making are made.
		 * @return {@link SetUp}.
		 */
		SetUp setUp(Path folder, Made made);

		/**
		 * Opens the AI's AWS console, signed in read only, at the operations
		 * stack, and the web window for the person at the same page, where they
		 * change what the AI finds is needed, as their administrator.
		 *
		 * @param folder Folder of the project.
		 * @return {@link #INVESTIGATING}, or {@link #NOT_INVESTIGATING} when the
		 *         AWS console window could not be opened.
		 */
		default String investigate(Path folder) {
			return NOT_INVESTIGATING;
		}

		/**
		 * Readies the AI's AWS console, signed in read only, at the release
		 * pipeline, to look into why a push or deploy failed. The person's
		 * windows are left as they are.
		 *
		 * @param folder Folder of the project.
		 * @return {@link #INVESTIGATING}, or {@link #NOT_INVESTIGATING} when the
		 *         console is not there.
		 */
		default String lookInto(Path folder) {
			return NOT_INVESTIGATING;
		}

		/**
		 * Ends investigating, closing the AWS console window.
		 */
		default void endInvestigation() {
			// Nothing open
		}

		/**
		 * Hands the web window back to the AI, should OfficeAssistant have given
		 * it to the person for the release, such as to change something in AWS.
		 * One the person took by pressing Browse the web stays theirs.
		 */
		default void handBack() {
			// Nothing given
		}

		/**
		 * How the release pipeline's run of a commit is going.
		 *
		 * @param run    {@link #RUN_NONE}, {@link #RUN_RUNNING},
		 *               {@link #RUN_SUCCEEDED}, {@link #IMAGE_NOT_FOUND},
		 *               {@link #DEPLOY_FAILED} or {@link #FAILED}, else
		 *               {@link #NOT_CONNECTED}.
		 * @param action Action running, {@link #ACTION_CHECK_VERSION} or
		 *               {@link #ACTION_DEPLOY}, or <code>null</code>.
		 * @param parts  While deploying, how many of the application's parts AWS
		 *               has made, or <code>null</code>.
		 */
		record Run(String run, String action, Parts parts) {

			/**
			 * Instantiate, with no parts told.
			 *
			 * @param run    How the run is going.
			 * @param action Action running, or <code>null</code>.
			 */
			public Run(String run, String action) {
				this(run, action, null);
			}
		}

		/**
		 * Reads how the pipeline's latest run of a commit is going, in the narrow
		 * sign in.
		 *
		 * @param folder Folder of the project.
		 * @param commit Commit.
		 * @param start  Whether to start a run of the commit first, as nothing
		 *               else starts one.
		 * @return {@link Run}.
		 */
		Run run(Path folder, String commit, boolean start);

		/**
		 * Reads what is deployed, once the pipeline deployed it: its address, and
		 * when asked, whether its first administrator is still to be added, which
		 * needs the person's full sign in to read its users.
		 *
		 * @param folder  Folder of the project.
		 * @param isAsked Whether to find if the first administrator is needed.
		 * @return {@link Answer}, {@link #DEPLOYED} with the address, else
		 *         {@link #NOT_CONNECTED} or {@link #FAILED}.
		 */
		Answer deployed(Path folder, boolean isAsked);

		/**
		 * Fetches {@link Git#MAIN} from where the code is kept, in the narrow
		 * sign in, into {@link #KEPT_MAIN}, leaving the project's own branches as
		 * they are.
		 *
		 * @param folder Folder of the project.
		 * @return {@link #FETCHED}, {@link #NOT_FOUND} when nothing is kept yet,
		 *         {@link #NOT_SET_UP}, {@link #NOT_CONNECTED} or {@link #FAILED}.
		 */
		default String fetch(Path folder) {
			return NOT_SET_UP;
		}

		/**
		 * Pushes a branch to where the code is kept, in the narrow sign in. A
		 * push starts nothing.
		 *
		 * @param folder Folder of the project.
		 * @param branch Branch, such as {@link Git#MAIN} or
		 *               {@link Change#RELEASE_BRANCH}.
		 * @return {@link Answer}, {@link #PUSHED}, {@link #NOT_CONNECTED} or
		 *         {@link #PUSH_FAILED}.
		 */
		Answer push(Path folder, String branch);

		/**
		 * Pushes a prototype's branch to where the code is kept, in the narrow
		 * sign in, replacing what is kept of it, as only this computer works on
		 * it and going back rewrites it.
		 *
		 * @param folder Folder of the project.
		 * @param branch Branch of the prototype.
		 * @return {@link Answer}, {@link #PUSHED}, {@link #NOT_CONNECTED} or
		 *         {@link #PUSH_FAILED}.
		 */
		default Answer pushPrototype(Path folder, String branch) {
			return this.replace(folder, branch);
		}

		/**
		 * Pushes a branch to where the code is kept, in the narrow sign in,
		 * replacing what is kept of it, as for a prototype's branch.
		 *
		 * @param folder Folder of the project.
		 * @param branch Branch.
		 * @return {@link Answer}, {@link #PUSHED}, {@link #NOT_CONNECTED},
		 *         {@link #CODE_GONE} or {@link #PUSH_FAILED}.
		 */
		default Answer replace(Path folder, String branch) {
			return this.push(folder, branch);
		}

		/**
		 * Pushes a branch to where the code is kept, in the narrow sign in, only
		 * if what is kept of it is still as last seen, replacing it, as for the
		 * release branch, the lock, so two computers never replace each other's
		 * without knowing.
		 *
		 * @param folder   Folder of the project.
		 * @param branch   Branch.
		 * @param expected Commit kept of it as last seen, or <code>null</code>
		 *                 when it must not be kept.
		 * @return {@link Answer}, {@link #PUSHED}, {@link #PUSH_REJECTED} when not
		 *         as last seen, {@link #NOT_CONNECTED}, {@link #CODE_GONE} or
		 *         {@link #PUSH_FAILED}.
		 */
		default Answer lease(Path folder, String branch, String expected) {
			return this.push(folder, branch);
		}

		/**
		 * Fetches a branch from where the code is kept, in the narrow sign in,
		 * to <code>refs/remotes/codecommit/</code> and its name, such as
		 * {@link #KEPT_RELEASE}.
		 *
		 * @param folder Folder of the project.
		 * @param branch Branch.
		 * @return {@link #FETCHED}, {@link #NOT_FOUND} when there is no such
		 *         branch, {@link #NOT_SET_UP} when the code is not kept,
		 *         {@link #NOT_CONNECTED} or {@link #FAILED}.
		 */
		default String fetch(Path folder, String branch) {
			return Git.MAIN.equals(branch) ? this.fetch(folder) : NOT_FOUND;
		}

		/**
		 * What {@link #history(Path)} read.
		 *
		 * @param status  {@link #READ}, {@link #NOT_DEPLOYED},
		 *                {@link #NOT_CONNECTED} or {@link #FAILED}.
		 * @param applied Migrations applied, in order, each with its
		 *                <code>version</code>, <code>script</code> and
		 *                <code>checksum</code>, once read.
		 */
		record History(String status, List<Map<String, Object>> applied) {
		}

		/**
		 * Reads the migrations applied to the database that is live, with the
		 * person's full sign in, only reading.
		 *
		 * @param folder Folder of the project.
		 * @return {@link History}.
		 */
		default History history(Path folder) {
			return new History(NOT_DEPLOYED, List.of());
		}

		/**
		 * Deletes a branch from where the code is kept, in the narrow sign in,
		 * only if it is still as last seen, such as the release branch once
		 * released, so a lock another computer took meanwhile is never deleted.
		 * One not there is deleted.
		 *
		 * @param folder   Folder of the project.
		 * @param branch   Branch.
		 * @param expected Commit kept of it as last seen.
		 * @return {@link #DELETED}, {@link #PUSH_REJECTED} when not as last seen,
		 *         {@link #NOT_CONNECTED} or {@link #FAILED}.
		 */
		default String deleteBranch(Path folder, String branch, String expected) {
			return DELETED;
		}

		/**
		 * A field of a way of making an administrator, typed on the page.
		 *
		 * @param name     Name its answer is given by.
		 * @param label    What the person reads.
		 * @param isSecret Whether it is never shown, such as a password.
		 */
		record AdministratorField(String name, String label, boolean isSecret) {
		}

		/**
		 * A way the live application has of making an administrator, as its
		 * plug ins declare it, never known to OfficeAssistant itself.
		 *
		 * @param id            Id, such as <code>google</code>.
		 * @param label         What the person reads, such as <code>Google</code>.
		 * @param signInAddress Address to sign in at in the web window, or
		 *                      <code>null</code> when made from its fields.
		 * @param fields        {@link AdministratorField} instances to type.
		 */
		record AdministratorWay(String id, String label, String signInAddress, List<AdministratorField> fields) {
		}

		/**
		 * The ways the live application has of making an administrator.
		 *
		 * @param status {@link #READ}, {@link #NOT_DEPLOYED},
		 *               {@link #NOT_CONNECTED} or {@link #FAILED}.
		 * @param ways   Each {@link AdministratorWay}, none when the application
		 *               has no way of signing in.
		 */
		record Ways(String status, List<AdministratorWay> ways) {
		}

		/**
		 * Reads the ways the live application has of making an administrator.
		 *
		 * @param folder Folder of the project.
		 * @return {@link Ways}.
		 */
		default Ways administratorWays(Path folder) {
			return new Ways(READ, List.of());
		}

		/**
		 * Gives the person the web window, at a page of the live application to
		 * sign in at.
		 *
		 * @param address Address of the page.
		 */
		default void openSignIn(String address) {
			// Nothing to open by default
		}

		/**
		 * Reads the cookies the web window holds for the live application, as a
		 * browser sends them, never told the AI.
		 *
		 * @param address Address of the live application.
		 * @return Cookies, or <code>null</code> when none or not read.
		 */
		default String readCookies(String address) {
			return null;
		}

		/**
		 * What making an administrator answered.
		 *
		 * @param status  {@link #ADDED}, {@link #NOT_SIGNED_IN},
		 *                {@link #NOT_VALID}, {@link #NO_SUCH_WAY},
		 *                {@link #NOT_DEPLOYED}, {@link #NOT_CONNECTED} or
		 *                {@link #FAILED}.
		 * @param message Why it is not valid, in plain words, never quoting what
		 *                was typed, else <code>null</code>.
		 */
		record Added(String status, String message) {
		}

		/**
		 * Makes an administrator of the live application by one of its ways,
		 * with what the person typed, or who signed in in the web window.
		 *
		 * @param folder  Folder of the project.
		 * @param way     Id of the way.
		 * @param answers Answers to its fields, by name, never written down.
		 * @param cookies Cookies of the live application in the web window, or
		 *                <code>null</code>.
		 * @return {@link Added}.
		 */
		default Added addAdministrator(Path folder, String way, Map<String, String> answers, String cookies) {
			return new Added(ADDED, null);
		}

		/**
		 * Always connected, and every step works, for tests not of going live.
		 */
		Live WORKS = new Live() {

			@Override
			public boolean isConnected() {
				return true;
			}

			@Override
			public boolean isRegionChosen(Git git) {
				return true;
			}

			@Override
			public Operations operations(Path folder) {
				return new Operations(OPERATIONS_CURRENT);
			}

			@Override
			public SetUp setUp(Path folder, Made made) {
				return new SetUp(SET_UP, null);
			}

			@Override
			public Answer push(Path folder, String branch) {
				return new Answer(PUSHED, null);
			}

			@Override
			public Run run(Path folder, String commit, boolean start) {
				return new Run(RUN_SUCCEEDED, null);
			}

			@Override
			public Answer deployed(Path folder, boolean isAsked) {
				return new Answer(DEPLOYED, null);
			}
		};
	}

	/**
	 * Told what the AI does during its turn, so the person sees it working.
	 */
	public interface Activity {

		/**
		 * The AI started one of OfficeBuild's tools.
		 *
		 * @param name Name of the tool, such as <code>build</code>.
		 */
		void tool(String name);

		/**
		 * The AI said something.
		 *
		 * @param text What it said.
		 */
		void said(String text);
	}

	/**
	 * Has the AI do a stage.
	 */
	@FunctionalInterface
	public interface Ai {

		/**
		 * Asks the AI, in a session of its own, returning once its turn ends.
		 *
		 * @param project     Project worked on.
		 * @param instruction Fixed instruction.
		 * @return {@link Turn}.
		 */
		Turn turn(String project, String instruction);

		/**
		 * Asks the AI, in a session of its own, returning once its turn ends, and
		 * telling what it does along the way.
		 *
		 * @param project     Project worked on.
		 * @param instruction Fixed instruction.
		 * @param activity    {@link Activity}.
		 * @return {@link Turn}.
		 */
		default Turn turn(String project, String instruction, Activity activity) {
			return this.turn(project, instruction);
		}

		/**
		 * Ends the turn under way, if any, as the person cancelled.
		 */
		default void cancel() {
		}

		/**
		 * Asks the AI for the person's advice while going live, in one session
		 * kept until {@link #endAdvice()}, so it follows on, returning once its
		 * turn ends.
		 *
		 * @param project     Project worked on.
		 * @param instruction Instruction, holding what the person asked.
		 * @param activity    {@link Activity}.
		 * @return {@link Turn}.
		 */
		default Turn advise(String project, String instruction, Activity activity) {
			return this.turn(project, instruction, activity);
		}

		/**
		 * Ends the session of advice, as going live ended.
		 */
		default void endAdvice() {
		}
	}

	/**
	 * OfficeBuild's <code>check</code>.
	 */
	public interface Checker {

		/**
		 * Builds the application and runs every test, then checks the quality of
		 * its code if asked, and measures how much of the change the tests ran if
		 * asked.
		 *
		 * @param isQuality Whether to check the quality of the code.
		 * @param since     Commit the lines changed since are measured, or
		 *                  <code>null</code> to not measure.
		 * @return {@link Checked}.
		 */
		Checked check(boolean isQuality, String since);

		/**
		 * Runs the tests as they are now against the code of an earlier commit.
		 *
		 * @param before Commit holding the code before the change.
		 * @return {@link Release#CHECKED} when every test passed there,
		 *         {@link Release#CHECK_FAILED} when one failed, else
		 *         {@link Release#NOT_CHECKED}.
		 */
		String checkBefore(String before);

		/**
		 * Checks the project's migrations can be applied while the code that is
		 * live keeps running, as OfficeBuild's <code>officebuild:schema</code>.
		 *
		 * @param folder  Folder of the project.
		 * @param live    Commit of the code that is live.
		 * @param history File of the migrations applied to the database that is
		 *                live.
		 * @return {@link Schema}.
		 */
		default Schema checkSchema(Path folder, String live, Path history) {
			return new Schema(CHECKED, null);
		}
	}

	/**
	 * What {@link Checker#checkSchema(Path, String, Path)} answered.
	 *
	 * @param status  {@link Release#CHECKED}, one of
	 *                {@link Release#SCHEMA_STATUSES}, or another when not
	 *                checked.
	 * @param message What is wrong, naming the migration, for the AI, or
	 *                <code>null</code>.
	 */
	public record Schema(String status, String message) {
	}

	/**
	 * What {@link Checker#check(boolean, String)} answered.
	 *
	 * @param status   {@link Release#CHECKED}, {@link Release#CHECK_FAILED}, or
	 *                 {@link Release#QUALITY_FAILED} when the tests passed but
	 *                 the quality of the code did not.
	 * @param coverage How much of the change the tests ran, as OfficeBuild's
	 *                 <code>check</code> answers it, or <code>null</code> when
	 *                 not measured.
	 * @param security What the security tools found, as OfficeBuild's
	 *                 <code>check</code> answers it with the quality, or
	 *                 <code>null</code>.
	 */
	public record Checked(String status, Map<String, Object> coverage, Map<String, Object> security) {

		/**
		 * Answers a status and how much of the change the tests ran.
		 *
		 * @param status   Status.
		 * @param coverage How much of the change the tests ran, or
		 *                 <code>null</code>.
		 */
		public Checked(String status, Map<String, Object> coverage) {
			this(status, coverage, null);
		}

		/**
		 * Answers a status, with nothing measured.
		 *
		 * @param status Status.
		 * @return {@link Checked}.
		 */
		public static Checked of(String status) {
			return new Checked(status, null);
		}
	}

	/**
	 * Answer of {@link Checker#checkBefore(String)} when every test passed.
	 */
	public static final String CHECKED = "checked";

	/**
	 * Answer of {@link Checker#checkBefore(String)} when the code before the
	 * change could not be made, so nothing was checked. The tests stage then
	 * fails with it, as a try.
	 */
	public static final String NOT_CHECKED = "not_checked";

	/**
	 * Tries for each stage.
	 */
	public static final int TRIES = 3;

	/**
	 * Trailer naming the stage a commit passed.
	 */
	public static final String TRAILER = "Release-Stage";

	/**
	 * File of the AI's summary of the change, in the change's folder.
	 */
	public static final String RELEASE_FILE = "release.json";

	/**
	 * File saying why a change needs no new test, in the change's folder.
	 */
	public static final String TESTS_FILE = "tests.json";

	/**
	 * Format of {@link #TESTS_FILE}.
	 */
	public static final int TESTS_VERSION = 1;

	/**
	 * The reasons a change needs no new test: it only alters how the
	 * application looks, or only its configuration.
	 */
	static final Set<String> NO_TESTS_REASONS = Set.of("looks_only", "configuration_only");

	/**
	 * File of what the security check found, in the change's folder.
	 */
	public static final String SECURITY_FILE = "security.json";

	/**
	 * File of the measures of the change's quality, in the change's folder.
	 */
	public static final String QUALITY_FILE = "quality.json";

	/**
	 * Version of {@link #QUALITY_FILE}.
	 */
	public static final int QUALITY_VERSION = 1;

	/**
	 * Format of {@link #RELEASE_FILE}.
	 */
	public static final int RELEASE_VERSION = 1;

	/**
	 * Format of {@link #SECURITY_FILE}.
	 */
	public static final int SECURITY_VERSION = 1;

	/**
	 * File of what the security tools found below the severity followed up,
	 * kept for a later change, in the change's folder.
	 */
	public static final String SECURITY_FOUND_FILE = "security-found.json";

	/**
	 * Version of {@link #SECURITY_FOUND_FILE}.
	 */
	public static final int SECURITY_FOUND_VERSION = 1;

	/**
	 * Severities of a finding, most severe first.
	 */
	public static final List<String> SEVERITIES = List.of("critical", "high", "medium", "low");

	/**
	 * Files left out of a change's size, as the tools write them.
	 */
	private static final String[] LOCK_FILES = { ":(glob)**/pnpm-lock.yaml", ":(glob)**/package-lock.json",
			":(glob)**/yarn.lock" };

	/**
	 * Names of the lock files, which the tools write.
	 */
	private static final Set<String> LOCK_FILE_NAMES = Set.of("pnpm-lock.yaml", "package-lock.json", "yarn.lock");

	/**
	 * Outcomes of an attack.
	 */
	public static final Set<String> ATTACK_OUTCOMES = Set.of("refused", "allowed", "issue");

	/**
	 * Who an attack was tried as, when not signed in.
	 */
	public static final String SIGNED_OUT = "signed_out";

	/**
	 * Folder of the API's paths, in a module's resources.
	 */
	static final String API_FOLDER = "src/main/resources/officefloor/rest";

	/**
	 * Methods of an API's path, ending its file's name.
	 */
	private static final List<String> METHODS = List.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS");

	/**
	 * Folders never holding the application's own API.
	 */
	private static final Set<String> NOT_SOURCE = Set.of(".git", "node_modules", "target", "dist", ".release");

	/**
	 * Folder of the seed users, each pool a JSON file.
	 */
	static final String SEED_USERS = "seed/users";

	/**
	 * Folder of what OfficeAssistant writes for the release, which Git ignores.
	 */
	public static final String WORK_FOLDER = ".release";

	/**
	 * File of the prototype's whole change, in {@link #WORK_FOLDER}.
	 */
	public static final String DIFF_FILE = "prototype.diff";

	/**
	 * File of each request the application answers, in {@link #WORK_FOLDER}, as
	 * OfficeBuild's MCP server records them when started with
	 * <code>--requests</code>. Emptied as the security stage starts, so its
	 * attack is proven made.
	 */
	public static final String REQUESTS_FILE = "requests.jsonl";

	/**
	 * File of where a paused run carries on, in {@link #WORK_FOLDER}.
	 */
	public static final String PAUSE_FILE = "paused.json";

	/**
	 * Format of {@link #PAUSE_FILE}.
	 */
	public static final int PAUSE_VERSION = 1;

	/**
	 * Folder of the black box tests.
	 */
	static final String TESTS = "tests";

	/**
	 * Folder of the seed data.
	 */
	static final String SEED = "seed";

	/**
	 * Folder of the key value store's seed data, a file for each table.
	 */
	static final String SEED_STORE = "seed/store";

	/**
	 * Status of a stage that passed.
	 */
	public static final String PASSED = "passed";

	/**
	 * Status of the tests stage when no file in <code>tests</code> was added or
	 * changed.
	 */
	public static final String NO_TESTS = "no_tests";

	/**
	 * Status of the tests stage when every test passed against the code before
	 * the change, so none tests it.
	 */
	public static final String NOT_TESTING_CHANGE = "not_testing_change";

	/**
	 * Status of a stage when OfficeBuild's <code>check</code> did not pass.
	 */
	public static final String CHECK_FAILED = "check_failed";

	/**
	 * Status of the clean code and security stages when the tests passed, but
	 * the code did not pass OfficeBuild's quality rules.
	 */
	public static final String QUALITY_FAILED = "quality_failed";

	/**
	 * Status of a stage that changed or removed a test.
	 */
	public static final String TESTS_CHANGED = "tests_changed";

	/**
	 * Status of the clean code stage when a field or key of the key value
	 * store's seed data on {@link Git#MAIN}, which is live, is gone from the
	 * change's seed data, so entries already kept may no longer be read.
	 */
	public static final String STORE_SHAPE_CHANGED = "store_shape_changed";

	/**
	 * Folder of the database's migrations, in the project.
	 */
	public static final String MIGRATIONS = "app/src/main/resources/db/migration";

	/**
	 * Status of the clean code stage when a migration already applied to the
	 * database that is live was changed, rather than followed by a new one.
	 */
	public static final String MIGRATION_CHANGED = "migration_changed";

	/**
	 * Status of the clean code stage when a migration already applied to the
	 * database that is live is gone.
	 */
	public static final String MIGRATION_MISSING = "migration_missing";

	/**
	 * Status of the clean code stage when a new migration is older than one
	 * already applied, so would never be applied.
	 */
	public static final String MIGRATION_OUT_OF_ORDER = "migration_out_of_order";

	/**
	 * Status of the clean code stage when a migration does what DSQL refuses.
	 */
	public static final String MIGRATION_REFUSED = "migration_refused";

	/**
	 * Status of the clean code stage when, part way along the path from the
	 * code that is live to the change's migrations, the code that is live no
	 * longer matches the tables, so a table or column it maps is removed too
	 * soon.
	 */
	public static final String SCHEMA_CLEANED_TOO_SOON = "schema_cleaned_too_soon";

	/**
	 * Status of the clean code stage when the tables made along the path from
	 * the code that is live differ from those made by all the change's
	 * migrations from empty.
	 */
	public static final String SCHEMA_PATH_DIFFERS = "schema_path_differs";

	/**
	 * Status of the clean code stage when the migrations could not be checked
	 * against the code that is live.
	 */
	public static final String SCHEMA_NOT_CHECKED = "schema_not_checked";

	/**
	 * Statuses of checking the migrations against what is live.
	 */
	static final List<String> SCHEMA_STATUSES = List.of(MIGRATION_CHANGED, MIGRATION_MISSING, MIGRATION_OUT_OF_ORDER,
			MIGRATION_REFUSED, SCHEMA_CLEANED_TOO_SOON, SCHEMA_PATH_DIFFERS, SCHEMA_NOT_CHECKED);

	/**
	 * Statuses of a change not keeping what the application that is live
	 * already keeps.
	 */
	static final List<String> KEPT_STATUSES = Stream
			.concat(Stream.of(STORE_SHAPE_CHANGED), SCHEMA_STATUSES.stream()).toList();

	/**
	 * File in {@link #WORK_FOLDER} keeping the migrations applied to the
	 * database that is live, as read from AWS as the release started, then
	 * again going live. OfficeBuild checks the change against it, and its
	 * <code>live_migrations</code> answers the AI from it while releasing.
	 * It holds a status, {@link #DATABASE_LIVE}, {@link #NO_DATABASE} or
	 * {@link #NOT_READ}, and what is applied.
	 */
	public static final String HISTORY_FILE = "history.json";

	/**
	 * Status of the migrations that are live when the database is live, with
	 * migrations applied.
	 */
	public static final String DATABASE_LIVE = "live";

	/**
	 * Status of the migrations that are live when the application has no
	 * database that is live, so every migration is still the change's own.
	 */
	public static final String NO_DATABASE = "no_database";

	/**
	 * Status of the migrations that are live when they could not be read from
	 * AWS.
	 */
	public static final String NOT_READ = "not_read";

	/**
	 * Status of the history read, as OfficeBuild answers it.
	 */
	public static final String READ = "read";

	/**
	 * Status of the history read when nothing is deployed.
	 */
	public static final String NOT_DEPLOYED = "not_deployed";

	/**
	 * Status of the clean code stage without a valid {@link #RELEASE_FILE}.
	 */
	public static final String NO_SUMMARY = "no_summary";

	/**
	 * Status of the security stage without a valid {@link #SECURITY_FILE}.
	 */
	public static final String NO_REPORT = "no_report";

	/**
	 * Status of the security stage with a finding not fixed.
	 */
	public static final String NOT_FIXED = "not_fixed";

	/**
	 * Status of the security stage when an endpoint was not attacked signed out
	 * and as a seed user of each role.
	 */
	public static final String NOT_ATTACKED = "not_attacked";

	/**
	 * Status of the security stage when a finding fixed names no test in
	 * <code>tests</code> repeating its attack.
	 */
	public static final String NO_TEST = "no_test";

	/**
	 * Status when the run itself failed, such as Git failing.
	 */
	public static final String FAILED = "failed";

	/**
	 * Status: final review's fixes changed more lines than the limit, so the
	 * change went back to prototyping.
	 */
	public static final String TOO_MANY_FIXES = "too_many_fixes";



	/**
	 * The AI's reason when its provider is too busy.
	 */
	static final String BUSY = "busy";

	/**
	 * Why a run paused: OfficeAssistant itself failed checking the change, which
	 * only a newer OfficeAssistant can mend, as in {@link #isFault(Stage, String)}.
	 */
	public static final String OFFICEASSISTANT_FAULT = "officeassistant_fault";

	/**
	 * The reasons that pause the run, as they are not the change's, and trying
	 * again at once can not help: the AI's, and what the person does in AWS.
	 */
	static final Set<String> PAUSING = Set.of("signed_out", "billing", BUSY, ReleaseAi.SILENT, NOT_CONNECTED,
			FREE_ACCOUNT_PLAN, NO_FREE_PLAN_LEFT, OPERATIONS_NEWER, SET_UP_FAILED, IN_AWS, BUDGET_NEEDED, DOMAIN_NEEDED,
			ADDRESS_CHANGED, SECRETS_NEEDED, OFFICEASSISTANT_FAULT);

	/**
	 * Indicates whether a status means OfficeAssistant itself failed, never the
	 * change: the tests could not be run against the code before the change, or
	 * the migrations' path differs, which the checks before it always catch. Trying
	 * again, or going back, can not mend it.
	 *
	 * @param stage  {@link Stage} checked.
	 * @param status Status it found.
	 * @return <code>true</code> if OfficeAssistant's own fault.
	 */
	static boolean isFault(Stage stage, String status) {
		return ((stage == Stage.TESTS) && NOT_CHECKED.equals(status)) || SCHEMA_PATH_DIFFERS.equals(status);
	}

	/**
	 * Longest a run waits for a busy provider, before trying once more.
	 */
	static final Duration BUSY_WAIT = Duration.ofMinutes(1);

	/**
	 * Longest to wait for the application to start, for the AI to attack it.
	 * Building it from nothing takes minutes.
	 */
	static final Duration RUN_TIMEOUT = Duration.ofMinutes(5);

	/**
	 * Largest file of the AI's read.
	 */
	private static final long MAX_FILE = 256 * 1024;

	/**
	 * JSON mapper.
	 */
	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * Singleton used by the web server.
	 */
	private static Release singleton = null;

	/**
	 * Obtains the release run.
	 *
	 * @return {@link Release}.
	 */
	public static synchronized Release get() {
		if (singleton == null) {
			singleton = new Release(Person.of(), ReleaseSettings.of(), () -> {
				AiStatus status = AiStatusLogic.getAiStatusFrom(AiClient.getAiUrl());
				return status.available ? status.provider : null;
			}, new ReleaseAi(AiClient.getAiUrl()), new Checker() {

				@Override
				public Checked check(boolean isQuality, String since) {
					return Application.check(isQuality, since);
				}

				@Override
				public String checkBefore(String before) {
					return Application.checkBefore(before);
				}

				@Override
				public Schema checkSchema(Path folder, String live, Path history) {
					return Application.checkSchema(folder, live, history);
				}
			}, new Tools() {

				@Override
				public void serve(Path folder, boolean isReleasing) {
					Projects.get().serve(folder, isReleasing);
				}

				@Override
				public void stop(Path folder) {
					Application.get().stop();
				}

				@Override
				public void run(Path folder) {
					Application.get().start(Projects.get().trying(), Projects.get().version());
					try {
						Application.get().awaitStarted(RUN_TIMEOUT);
					} catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
					}
				}
			}, () -> {
				// Started again for the person, as the run built it, or went back
				Application.get().start(Projects.get().trying(), Projects.get().version());
			}, (run) -> {
				Thread thread = new Thread(run, "Releasing");
				thread.setDaemon(true);
				thread.start();
			}).live(new GoingLive());
		}
		return singleton;
	}

	/**
	 * Specifies the {@link Release} the web server uses, for testing.
	 *
	 * @param release {@link Release}.
	 */
	static synchronized void use(Release release) {
		singleton = release;
	}

	/**
	 * Reads the stage reached from Git: a release branch, or the change's branch
	 * ending in the tests stage's commit.
	 *
	 * @param git {@link Git} of the project.
	 * @return {@link Reached}, or <code>null</code> when not releasing.
	 * @throws Git.GitException If Git fails.
	 */
	public static Reached reached(Git git) throws Git.GitException {
		String branch = git.branch();
		String id = Change.releaseId(git);
		if (id != null) {
			if (git.isMergedInto("HEAD", Git.MAIN)) {
				// Merged once live, so going live ends where it stopped
				return new Reached(id, Stage.GOING_LIVE);
			}
			List<String> passed = git.trailers(TRAILER, Git.MAIN + "..HEAD");
			Stage stage = passed.contains(Stage.SECURITY.id()) ? Stage.GOING_LIVE
					: passed.contains(Stage.CLEAN_CODE.id()) ? Stage.REVIEW : Stage.CLEAN_CODE;
			return new Reached(id, stage);
		}
		id = Change.changeId(branch);
		if (id == null) {
			return null;
		} else if (git.trailers(TRAILER, "-1", "HEAD").contains(Stage.TESTS.id())) {
			return new Reached(id, Stage.CLEAN_CODE);
		}
		// Paused writing the tests, which Git shows nothing of
		Paused paused = paused(git.folder());
		return ((paused != null) && (paused.stage() == Stage.TESTS)) ? new Reached(id, Stage.TESTS) : null;
	}

	/**
	 * Reads where a paused run carries on.
	 *
	 * @param folder Folder of the project.
	 * @return {@link Paused}, or <code>null</code> when not paused.
	 */
	public static Paused paused(Path folder) {
		JsonNode pause = read(folder.resolve(WORK_FOLDER).resolve(PAUSE_FILE));
		if ((pause == null) || (pause.path("version").asInt(-1) != PAUSE_VERSION)) {
			return null;
		}
		Stage stage = null;
		for (Stage candidate : Stage.values()) {
			if ((candidate != Stage.READY) && candidate.id().equals(pause.path("stage").asString(""))) {
				stage = candidate;
			}
		}
		int attempt = pause.path("attempt").asInt(0);
		String reason = pause.path("reason").asString("");
		if ((stage == null) || (attempt < 1) || (attempt > TRIES) || !PAUSING.contains(reason)) {
			return null;
		}
		String failed = pause.path("failed").isString() ? pause.path("failed").stringValue() : null;
		return new Paused(stage, attempt, failed, reason);
	}

	/**
	 * Obtains the fixed instruction for a stage.
	 *
	 * @param stage  {@link Stage}.
	 * @param id     Identifier of the change.
	 * @param failed Status the last try failed with, or <code>null</code> for the
	 *               first try.
	 * @return Instruction.
	 */
	static String instruction(Stage stage, String id, String failed) {
		return instruction(stage, id, failed, false);
	}

	/**
	 * Obtains the fixed instruction for a stage.
	 *
	 * @param stage   {@link Stage}.
	 * @param id      Identifier of the change.
	 * @param failed  Status the last try failed with, or <code>null</code> for
	 *                the first try.
	 * @param carryOn Whether the try stopped part way, as the run paused, so the
	 *                AI carries on from what is there.
	 * @return Instruction.
	 */
	static String instruction(Stage stage, String id, String failed, boolean carryOn) {
		return instruction(stage, id, failed, carryOn, ReleaseSettings.DEFAULT_FOLLOW_UP);
	}

	/**
	 * Obtains the fixed instruction for a stage.
	 *
	 * @param stage    {@link Stage}.
	 * @param id       Identifier of the change.
	 * @param failed   Status the last try failed with, or <code>null</code> for
	 *                 the first try.
	 * @param carryOn  Whether the try stopped part way, as the run paused, so
	 *                 the AI carries on from what is there.
	 * @param followUp Least severity followed up.
	 * @return Instruction.
	 */
	static String instruction(Stage stage, String id, String failed, boolean carryOn, String followUp) {
		String folder = Change.CHANGES + "/" + id;
		String instruction;
		switch (stage) {
		case TESTS:
			instruction = "Release the change " + id + ": the tests stage. Write black box tests for the change in `"
					+ TESTS + "`, from what the person asked for and what they did while trying it, so at least one"
					+ " fails without the change, as At the release in AGENTS.md says. If the change only alters how"
					+ " the application looks or its configuration, write `" + folder + "/" + TESTS_FILE
					+ "` instead. Then use check, with quality false, until it passes, as the quality of the code is"
					+ " checked once the change is made again cleanly.";
			break;
		case CLEAN_CODE:
			instruction = "Release the change " + id + ": the clean code stage. Make the change again cleanly from `"
					+ WORK_FOLDER + "/" + DIFF_FILE + "`, never changing `" + TESTS + "`, and write `" + folder + "/"
					+ RELEASE_FILE + "`, as At the release in AGENTS.md says. Then use check until it passes.";
			break;
		case SECURITY:
			instruction = "Release the change " + id + ": the security stage. Attack the running application"
					+ " as a person trying to break in would: every endpoint with request, signed out and as a seed"
					+ " user of each role, the sign in itself with the seed users' passwords, the pages through the"
					+ " window, and read the code. Fix every issue found, each with a test repeating its attack, and"
					+ " write `" + folder + "/" + SECURITY_FILE + "`, as At the release in AGENTS.md says. Never"
					+ " change or remove a test already there. Then use check until it passes.";
			break;
		case REVIEW:
			instruction = "Release the change " + id + ": final review. The person's fix is made, but did not pass"
					+ " its checks. Make it pass, keeping what the person asked for, and add or change a test in `"
					+ TESTS + "` when the fix changes what the application does. Then use check until it passes.";
			break;
		default:
			throw new IllegalArgumentException("No instruction for " + stage);
		}
		instruction += " " + NARRATE;
		if (failed != null) {
			instruction += " The last try failed: " + failed + ", " + why(failed, followUp) + ".";
		}
		return carryOn ? instruction + " " + CARRY_ON : instruction;
	}

	/**
	 * Told the AI with each stage, so the person watching sees it working.
	 */
	static final String NARRATE = "As you go, say in a sentence what you are doing, as the person is watching."
			+ " Say something at least every few minutes, even while you are thinking, as a turn that says and does"
			+ " nothing for " + ReleaseAi.SILENCE.toMinutes() + " minutes, while no tests run, is stopped.";

	/**
	 * Told the AI when carrying on a try that stopped part way.
	 */
	static final String CARRY_ON = "This try stopped part way, so carry on from what is already there.";

	/**
	 * Says what a status means, for the AI.
	 */
	private static String why(String status, String followUp) {
		switch (status) {
		case NO_TESTS:
			return "no file in `" + TESTS + "` was added or changed, and `" + TESTS_FILE
					+ "` gives no reason none is needed";
		case NOT_TESTING_CHANGE:
			return "every test passed against the code before the change, so none tests it";
		case NOT_CHECKED:
			return "the tests could not be run against the code before the change";
		case CHECK_FAILED:
			return "check did not pass";
		case QUALITY_FAILED:
			return "the tests passed, but the code broke the quality rules, which can not be changed or turned off";
		case TESTS_CHANGED:
			return "a test was changed or removed";
		case STORE_SHAPE_CHANGED:
			return "a field or key of an entry in `" + SEED_STORE + "` on `main`, which is live, is gone from the"
					+ " seed data, so what the application already keeps may no longer be read. Put it back, and"
					+ " read what is kept as Changing what is kept in AGENTS.md says";
		case MIGRATION_CHANGED:
			return "a migration already applied to the database that is live was changed. Put it back as it was,"
					+ " and make the change in a new migration, as Changing what is kept in AGENTS.md says";
		case MIGRATION_MISSING:
			return "a migration already applied to the database that is live is gone. Put it back as it was";
		case MIGRATION_OUT_OF_ORDER:
			return "a new migration is older than one already applied to the database that is live, so would never"
					+ " be applied. Give it the next version";
		case MIGRATION_REFUSED:
			return "a migration does what DSQL refuses, or is not named V<number>__<what>.sql";
		case SCHEMA_CLEANED_TOO_SOON:
			return "after a migration, the code that is live no longer matches the database, so a table or column it"
					+ " maps is removed too soon. Keep it, stop mapping it in this release, and remove it in a later"
					+ " one, as Changing what is kept in AGENTS.md says";
		case SCHEMA_PATH_DIFFERS:
			return "the migrations make different tables depending on how many were already applied. Make them give"
					+ " the same tables either way";
		case SCHEMA_NOT_CHECKED:
			return "the migrations could not be checked against the code that is live. Make sure the application"
					+ " builds, then use check until it passes";
		case NO_SUMMARY:
			return "`" + RELEASE_FILE + "` is missing, not valid, or has no summary";
		case NO_REPORT:
			return "`" + SECURITY_FILE + "` is missing or not valid";
		case NOT_FIXED:
			return "a finding at or above " + followUp + " severity is not fixed";
		case NOT_ATTACKED:
			return "an endpoint in `officefloor/rest` was not attacked signed out and as a seed user of each role,"
					+ " or an attack reported was not made on the application `run` started, as each request it"
					+ " answers is recorded";
		case NO_TEST:
			return "a finding fixed names no test in `" + TESTS + "` repeating its attack";
		default:
			return "the turn ended with that reason";
		}
	}

	/**
	 * {@link Person} releasing.
	 */
	private final Person person;

	/**
	 * {@link ReleaseSettings}.
	 */
	private final ReleaseSettings settings;

	/**
	 * {@link Tools}.
	 */
	private final Tools tools;

	/**
	 * {@link Live}.
	 */
	private volatile Live live = Live.WORKS;

	/**
	 * Attacks missing as the security stage was last judged, told the AI as it
	 * tries again.
	 */
	private volatile List<String> missingAttacks = List.of();

	/**
	 * What checking the migrations last found wrong, for the AI, or
	 * <code>null</code>.
	 */
	private volatile String schemaMessage = null;

	/**
	 * Obtains the AI's provider, such as <code>claude</code>.
	 */
	private final Supplier<String> provider;

	/**
	 * {@link Ai}.
	 */
	private final Ai ai;

	/**
	 * {@link Checker}.
	 */
	private final Checker checker;

	/**
	 * What the last check answered, only used by the run.
	 */
	private Checked lastChecked;

	/**
	 * The last check that passed, with the files it checked, only used by the
	 * run. A check of the same files, the same way, passes at once, as nothing
	 * it reads has changed.
	 */
	private record Passed(String files, boolean isQuality, String since, Checked checked) {
	}

	private Passed lastPassed;

	/**
	 * Findings the security stage's follow up names, only used by the run.
	 */
	private List<String> followUp = List.of();

	/**
	 * Run once the run ends, to start the application for the person again.
	 */
	private final Runnable after;

	/**
	 * Runs the run, in the background.
	 */
	private final Executor executor;

	/**
	 * Whether a run is under way.
	 */
	private boolean running = false;

	/**
	 * Number of the latest run.
	 */
	private long run = 0;

	/**
	 * Project of the latest run, or <code>null</code>.
	 */
	private String project = null;

	/**
	 * {@link Stage} of the latest run.
	 */
	private Stage stage = null;

	/**
	 * Try of the stage.
	 */
	private int attempt = 0;

	/**
	 * {@link Outcome} of the latest run.
	 */
	private Outcome outcome = Outcome.NONE;

	/**
	 * Status of the stage's last try.
	 */
	private String status = null;

	/**
	 * What the AI last said.
	 */
	private String message = null;

	/**
	 * What is being done in this try, or <code>null</code> while the AI works.
	 */
	private String doing = null;

	/**
	 * How many parts of what is being done are made, or <code>null</code>.
	 */
	private Parts parts = null;

	/**
	 * All the AI said in the latest run, in order.
	 */
	private final List<String> saidInRun = new java.util.ArrayList<>();

	/**
	 * Whether the AI said something during the turn under way.
	 */
	private boolean saidInTurn = false;

	/**
	 * Most kept of what the AI said in a run.
	 */
	static final int MAX_SAID = 200;

	/**
	 * When this try started, in milliseconds.
	 */
	private long tryStarted = System.currentTimeMillis();

	/**
	 * When this stage started in this run, in milliseconds.
	 */
	private long stageStarted = System.currentTimeMillis();

	/**
	 * When this run started, in milliseconds.
	 */
	private long runStarted = System.currentTimeMillis();

	/**
	 * Told what the AI does during its turn.
	 */
	private final Activity activity = new Activity() {

		@Override
		public void tool(String name) {
			Release.this.doing((name == null) || name.isBlank() ? null : name);
		}

		@Override
		public void said(String text) {
			Release.this.saying(text);
		}
	};

	/**
	 * Whether the person cancelled the run under way.
	 */
	private boolean cancelled = false;

	/**
	 * Longest to wait for a busy provider.
	 */
	private Duration busyWait = BUSY_WAIT;

	/**
	 * Instantiate.
	 *
	 * @param person   {@link Person} releasing.
	 * @param provider Obtains the AI's provider, such as <code>claude</code>.
	 * @param ai       {@link Ai}.
	 * @param checker  {@link Checker}.
	 * @param after    Run once each run ends.
	 * @param executor Runs the run.
	 */
	public Release(Person person, Supplier<String> provider, Ai ai, Checker checker, Runnable after,
			Executor executor) {
		this(person, ReleaseSettings.DEFAULT, provider, ai, checker, after, executor);
	}

	/**
	 * Instantiate.
	 *
	 * @param person   {@link Person} releasing.
	 * @param settings {@link ReleaseSettings}.
	 * @param provider Obtains the AI's provider, such as <code>claude</code>.
	 * @param ai       {@link Ai}.
	 * @param checker  {@link Checker}.
	 * @param after    Run once each run ends.
	 * @param executor Runs the run.
	 */
	public Release(Person person, ReleaseSettings settings, Supplier<String> provider, Ai ai, Checker checker,
			Runnable after, Executor executor) {
		this(person, settings, provider, ai, checker, (folder, isReleasing) -> {
			// Nothing served
		}, after, executor);
	}

	/**
	 * Instantiate.
	 *
	 * @param person   {@link Person} releasing.
	 * @param settings {@link ReleaseSettings}.
	 * @param provider Obtains the AI's provider, such as <code>claude</code>.
	 * @param ai       {@link Ai}.
	 * @param checker  {@link Checker}.
	 * @param tools    {@link Tools}, served for releasing as a run starts, and for
	 *                 prototyping as it ends, unless paused.
	 * @param after    Run once each run ends.
	 * @param executor Runs the run.
	 */
	public Release(Person person, ReleaseSettings settings, Supplier<String> provider, Ai ai, Checker checker,
			Tools tools, Runnable after, Executor executor) {
		this.person = person;
		this.tools = tools;
		this.settings = settings;
		this.provider = provider;
		this.ai = ai;
		this.checker = checker;
		this.after = after;
		this.executor = executor;
	}

	/**
	 * Specifies how long to wait for a busy provider, for testing.
	 *
	 * @param wait Longest to wait.
	 */
	/**
	 * What the AI builds with, OfficeBuild's MCP server, serving prototyping or
	 * releasing.
	 */
	@FunctionalInterface
	public interface Tools {

		/**
		 * Has the MCP server serve releasing, where the tests run and
		 * <code>check</code> is offered, or prototyping, where they are not.
		 *
		 * @param folder      Folder of the project.
		 * @param isReleasing Whether releasing, else prototyping.
		 */
		void serve(Path folder, boolean isReleasing);

		/**
		 * Starts the application, with its window open, so the AI attacks it
		 * running, through its window and OfficeBuild's <code>request</code>.
		 * Answers once it runs, or failed to start.
		 *
		 * @param folder Folder of the project.
		 */
		default void run(Path folder) {
			// Nothing run
		}

		/**
		 * Stops the application, so it is built to be deployed.
		 *
		 * @param folder Folder of the project.
		 */
		default void stop(Path folder) {
			// Nothing run
		}
	}

	/**
	 * Specifies how the application goes live.
	 *
	 * @param live {@link Live}.
	 * @return <code>this</code>.
	 */
	public Release live(Live live) {
		this.live = live;
		return this;
	}

	synchronized void busyWait(Duration wait) {
		this.busyWait = wait;
	}

	/**
	 * Indicates whether a run is under way, running or paused.
	 *
	 * @return <code>true</code> while running or paused.
	 */
	public synchronized boolean isRunning() {
		return this.running || (this.outcome == Outcome.PAUSED);
	}

	/**
	 * Measures the size of the prototype's change: the lines it adds and removes
	 * since it left {@link Git#MAIN}, counting what is not yet committed.
	 *
	 * @param git {@link Git} of the project, on the change's branch.
	 * @return {@link Size}.
	 * @throws Git.GitException If Git fails.
	 */
	public Size size(Git git) throws Git.GitException {
		List<String> excluded = new ArrayList<>(List.of(Change.CHANGES, TESTS, SEED, WORK_FOLDER, LIVE_FILE));
		excluded.addAll(List.of(LOCK_FILES));
		long lines = git.linesChanged(git.mergeBase(Git.MAIN, "HEAD"), excluded.toArray(String[]::new));
		return new Size(lines, this.settings.warnLines());
	}

	/**
	 * Starts releasing the change being prototyped, even when it is large, or
	 * carries on a paused release.
	 *
	 * @param folder  Folder of the project.
	 * @param project Project.
	 * @return {@link Status}.
	 */
	public Status start(Path folder, String project) {
		return this.start(folder, project, true);
	}

	/**
	 * Starts releasing the change being prototyped, carries on a paused
	 * release, or carries on from final review once the person says it looks
	 * good, to the security stage then going live.
	 *
	 * @param folder        Folder of the project.
	 * @param project       Project.
	 * @param isLargeWanted Whether the person was warned the change is large, and
	 *                      went on. Otherwise a large change is not started, so
	 *                      the person is warned first.
	 * @return {@link Status}.
	 */
	public Status start(Path folder, String project, boolean isLargeWanted) {
		return this.start(folder, project, isLargeWanted, false);
	}

	/**
	 * Another change's release, holding the release branch.
	 *
	 * @param id          Identifier of the change.
	 * @param summary     Its summary, once written, else <code>null</code>.
	 * @param isDeploying Whether it is deploying, so is not taken over.
	 * @param commit      Commit of the release branch as read, which taking it
	 *                    replaces only while still so.
	 * @param person      Who started the release, so the person can ask them,
	 *                    or know it was them on another computer, else
	 *                    <code>null</code>.
	 * @param started     When it was started, as ISO 8601, else
	 *                    <code>null</code>.
	 * @param stage       Identifier of the {@link Stage} it reached, else
	 *                    <code>null</code>.
	 */
	public record Held(String id, String summary, boolean isDeploying, String commit, String person, String started,
			String stage) {
	}

	/**
	 * The release last found held by another change as Release was pressed.
	 */
	private volatile Held held = null;

	/**
	 * Obtains the release found held by another change as Release was last
	 * pressed, for the person to be asked about.
	 *
	 * @return {@link Held}, or <code>null</code>.
	 */
	public Held held() {
		return this.held;
	}

	/**
	 * As {@link #start(Path, String, boolean)}, and given the person chose to
	 * release this change in place of another being released, takes the
	 * release branch from it, unless it is deploying.
	 *
	 * @param folder        Folder of the project.
	 * @param project       Project.
	 * @param isLargeWanted Whether the person went on with a large change.
	 * @param isTakeWanted  Whether the person chose to release this change in
	 *                      place of another holding the release branch.
	 * @return {@link Status}.
	 */
	public Status start(Path folder, String project, boolean isLargeWanted, boolean isTakeWanted) {
		Runnable run;
		synchronized (this) {
			if (this.running) {
				return Status.ALREADY_RELEASING;
			}
			Git git = new Git(folder);
			try {
				if (!git.isRepository()) {
					return Status.NOT_PROTOTYPING;
				}
				Reached reached = reached(git);
				Paused paused = (reached == null) ? null : paused(folder);
				if ((paused != null) && (reached.stage() == Stage.REVIEW) && (paused.stage() == Stage.REVIEW)) {
					// Carries on checking final review's fixes from where it paused
					run = this.beginReview(folder, project, reached.id(), paused, true);
				} else if ((paused != null) && ((paused.stage() == reached.stage())
						|| ((reached.stage() == Stage.REVIEW) && (paused.stage() == Stage.SECURITY)))) {
					// Carries on from where it paused
					run = this.begin(folder, project, reached.id(), paused);
				} else if ((reached != null) && (reached.stage() == Stage.REVIEW)) {
					// Looks good to the person, so on to the security stage
					if (isUnreviewed(git) || isFixing(git)) {
						return Status.NOT_REVIEWED;
					}
					if (!git.isClean()) {
						// What the person did while trying it a last time
						git.commitAll("Keep what was tried of the change " + reached.id() + " in final review",
								this.author(Person.OFFICEASSISTANT));
					}
					run = this.begin(folder, project, reached.id(), Stage.SECURITY);
				} else if (reached != null) {
					run = this.begin(folder, project, reached.id(), reached.stage());
				} else {
					String id = Change.changeId(git.branch());
					if ((id == null) || !git.has("HEAD",
							Change.CHANGES + "/" + id + "/" + Change.REQUIREMENTS_FILE)) {
						return Status.NOT_PROTOTYPING;
					}
					if (this.syncing) {
						return Status.SYNCING;
					}
					if (git.isMerging()) {
						return Status.JOINING;
					}
					if (!this.live.isConnected()) {
						// Signed in first, so what is live is read from AWS itself, and the
						// latest code taken in, as another may have released
						this.live.connect();
						return Status.NOT_CONNECTED;
					}
					if (pipeline(git) != null) {
						// A release branch this computer could not let go before, let go first
						this.letGoLeft(folder, git);

						// One change released at a time, by whoever holds the release branch, and
						// never started while that is not known
						Lock lock = this.readLock(folder, git);
						if (NOT_CONNECTED.equals(lock.status())) {
							this.live.connect();
							return Status.NOT_CONNECTED;
						} else if (!lock.isKnown()) {
							return Status.RELEASE_NOT_READ;
						}
						Held shown = this.held;
						Held held = lock.isFree() || lock.isMine(id) ? null : this.heldBy(folder, git, lock);
						this.held = held;
						if ((held != null) && held.isDeploying()) {
							return Status.RELEASE_DEPLOYING;
						} else if ((held != null) && isTakeWanted
								&& ((shown == null) || !held.commit().equals(shown.commit()))) {
							// Changed since the person was shown it, so they are asked again
							return Status.RELEASE_HELD;
						} else if ((held != null) && !isTakeWanted) {
							return Status.RELEASE_HELD;
						}
					}
					if (!isLargeWanted && size(git).isLarge()) {
						return Status.LARGE_CHANGE;
					}
					run = this.begin(folder, project, id, Stage.TESTS);
				}
			} catch (Git.GitException ex) {
				return Status.FAILED;
			}
		}
		this.executor.execute(run);
		return Status.STARTED;
	}

	/**
	 * Checks a fix of final review, once the AI's turn making it is done and the
	 * prompt kept with it.
	 *
	 * @param folder  Folder of the project.
	 * @param project Project.
	 * @return {@link Status#STARTED} when its check started, which starts the
	 *         application for the person again once done, else why not, such
	 *         as {@link Status#UNCHANGED} when no code changed.
	 */
	public Status review(Path folder, String project) {
		Runnable run;
		synchronized (this) {
			if (this.running) {
				return Status.ALREADY_RELEASING;
			}
			Git git = new Git(folder);
			try {
				Reached reached = git.isRepository() ? reached(git) : null;
				if ((reached == null) || (reached.stage() != Stage.REVIEW) || (paused(folder) != null)) {
					return Status.NOT_RELEASING;
				}
				if (!isUnreviewed(git)) {
					return Status.UNCHANGED;
				}
				run = this.beginReview(folder, project, reached.id(), new Paused(Stage.REVIEW, 1, null, null), false);
			} catch (Git.GitException ex) {
				return Status.FAILED;
			}
		}
		this.executor.execute(run);
		return Status.STARTED;
	}

	/**
	 * Obtains what final review shows of the release.
	 *
	 * @param folder Folder of the project.
	 * @return {@link Review}, or <code>null</code> when not in final review.
	 */
	public Review reviewOf(Path folder) {
		Git git = new Git(folder);
		try {
			Reached reached = git.isRepository() ? reached(git) : null;
			if ((reached == null) || (reached.stage() != Stage.REVIEW)) {
				return null;
			}
			Path changeFolder = folder.resolve(Change.CHANGES).resolve(reached.id());
			int testsAdded = (int) git.changedBetween(git.mergeBase(Git.MAIN, "HEAD"), "HEAD").stream()
					.filter((path) -> path.startsWith(TESTS + "/")).count();
			JsonNode noTests = read(changeFolder.resolve(TESTS_FILE));
			String reason = isNoTests(noTests) ? noTests.path("reason").asString() : null;
			JsonNode quality = read(changeFolder.resolve(QUALITY_FILE));
			Map<String, Object> coverage = null;
			if ((quality != null) && quality.path("coverage").isObject()) {
				coverage = mapper.convertValue(quality.path("coverage"), Map.class);
			}
			String candidate = candidate(git);
			long fixLines = (candidate == null) ? 0 : git.linesBetween(candidate, "HEAD", notCounted());
			JsonNode release = read(changeFolder.resolve(RELEASE_FILE));
			String summary = ((release != null) && release.path("summary").isString())
					? release.path("summary").asString()
					: null;
			return new Review(summary, testsAdded, reason, coverage, fixLines, this.settings.reviewFixLines());
		} catch (Git.GitException | RuntimeException ex) {
			return null;
		}
	}

	/**
	 * <p>
	 * Obtains what the page is told of the run of a project.
	 * <p>
	 * Git says when the project is being released with no run under way, as
	 * after OfficeAssistant restarts, so the run carries on from the stage
	 * reached, with its tries afresh.
	 *
	 * @param folder  Folder of the project.
	 * @param project Project.
	 * @return {@link View}.
	 */
	public View view(Path folder, String project) {
		Runnable run = null;
		View view;
		synchronized (this) {
			if (!this.running) {
				Reached reached = null;
				try {
					Git git = new Git(folder);
					reached = git.isRepository() ? reached(git) : null;
				} catch (Git.GitException ex) {
					// Not known
				}
				Paused reviewPaused = ((reached != null) && (reached.stage() == Stage.REVIEW)) ? paused(folder) : null;
				boolean unreviewed = false;
				try {
					unreviewed = (reached != null) && (reached.stage() == Stage.REVIEW) && (reviewPaused == null)
							&& isUnreviewed(new Git(folder));
				} catch (Git.GitException ex) {
					// Checked when next asked
				}
				if (reviewPaused != null) {
					// Waits for the person to carry on, even after a restart
					if (!project.equals(this.project) || (this.outcome != Outcome.PAUSED)) {
						this.project = project;
						this.message = null;
					}
					this.outcome = Outcome.PAUSED;
					this.stage = reviewPaused.stage();
					this.attempt = reviewPaused.attempt();
					this.status = reviewPaused.reason();
					return this.current();
				} else if (unreviewed) {
					// A fix committed but not checked, as OfficeAssistant stopped
					run = this.beginReview(folder, project, reached.id(), new Paused(Stage.REVIEW, 1, null, null),
							false);
				} else if ((reached != null) && (reached.stage() == Stage.REVIEW)) {
					// Waits for the person in final review
					boolean same = project.equals(this.project) && (this.outcome == Outcome.READY);
					return new View(same ? this.run : 0, Stage.REVIEW.id(), 0,
							Outcome.READY.name().toLowerCase(Locale.ROOT), null, same ? this.message : null);
				} else if (reached != null) {
					Paused paused = paused(folder);
					if ((paused != null) && (paused.stage() == Stage.GOING_LIVE)
							&& NOT_CONNECTED.equals(paused.reason()) && this.live.isKnownConnected()) {
						// Connected to AWS again, so going live carries on
						run = this.begin(folder, project, reached.id(), paused);
					} else if ((paused != null) && (paused.stage() == reached.stage())) {
						// Waits for the person to carry on, even after a restart
						if (!project.equals(this.project) || (this.outcome != Outcome.PAUSED)) {
							this.project = project;
							this.message = null;
						}
						this.outcome = Outcome.PAUSED;
						this.stage = paused.stage();
						this.attempt = paused.attempt();
						this.status = paused.reason();
						return this.current();
					}
					if (run == null) {
						String needs = null;
						try {
							needs = (reached.stage() == Stage.GOING_LIVE) ? this.needs(new Git(folder)) : null;
						} catch (Git.GitException ex) {
							needs = NOT_CONNECTED;
						}
						if (needs != null) {
							// Waits for the person to connect to AWS, or choose the Region
							boolean same = project.equals(this.project) && (this.outcome == Outcome.NEEDS_AWS);
							return new View(same ? this.run : 0, Stage.GOING_LIVE.id(), 0,
									Outcome.NEEDS_AWS.name().toLowerCase(Locale.ROOT), needs,
									same ? this.message : null, null, same ? List.copyOf(this.saidInRun) : List.of(), 0,
									null, same && this.advising);
						}
						run = this.begin(folder, project, reached.id(), reached.stage());
					}
				} else if (!project.equals(this.project) || ((this.outcome != Outcome.WENT_BACK)
						&& (this.outcome != Outcome.CANCELLED) && (this.outcome != Outcome.LIVE))) {
					// Started again since it ended, so how is said still
					if ((this.outcome == Outcome.NONE || !project.equals(this.project))
							&& this.takeUpEnded(folder, project)) {
						return this.current();
					}
					return new View(0, null, 0, Outcome.NONE.name().toLowerCase(Locale.ROOT), null, null);
				}
			} else if (!project.equals(this.project)) {
				return new View(0, null, 0, Outcome.NONE.name().toLowerCase(Locale.ROOT), null, null);
			}
			view = this.current();
		}
		if (run != null) {
			this.executor.execute(run);
		}
		return view;
	}

	/**
	 * Obtains the {@link View} of the latest run.
	 */
	private synchronized View current() {
		boolean isRunning = this.outcome == Outcome.RUNNING;
		long now = System.currentTimeMillis();
		return new View(this.run, (this.stage == null) ? null : this.stage.id(), this.attempt,
				this.outcome.name().toLowerCase(Locale.ROOT), this.status, this.message, isRunning ? this.doing : null,
				List.copyOf(this.saidInRun), isRunning ? Math.max(0, (now - this.tryStarted) / 1000) : 0,
				isRunning ? this.parts : null, this.advising,
				isRunning ? Math.max(0, (now - this.stageStarted) / 1000) : 0,
				isRunning ? Math.max(0, (now - this.runStarted) / 1000) : 0, null,
				(isRunning && DEPLOY_APPLICATION.equals(this.doing)) ? this.deploying : null);
	}

	/**
	 * Begins a run, returning what runs it.
	 */
	private Runnable begin(Path folder, String project, String id, Stage from) {
		return this.begin(folder, project, id, new Paused(from, 1, null, null), false);
	}

	/**
	 * Begins a run carrying on from where it paused, returning what runs it.
	 */
	private Runnable begin(Path folder, String project, String id, Paused paused) {
		return this.begin(folder, project, id, paused, true);
	}

	/**
	 * Begins a run, returning what runs it.
	 */
	private Runnable begin(Path folder, String project, String id, Paused from, boolean carryOn) {
		forgetEnded(folder);
		this.prepare(project, from, carryOn);
		return () -> this.release(folder, project, id, from, carryOn);
	}

	/**
	 * Begins checking final review's fixes, from where it starts or carries on,
	 * returning what runs it.
	 */
	private Runnable beginReview(Path folder, String project, String id, Paused from, boolean carryOn) {
		forgetEnded(folder);
		this.prepare(project, from, carryOn);
		return () -> this.review(folder, project, id, from, carryOn);
	}

	/**
	 * Notes a run under way, from where it starts.
	 */
	private void prepare(String project, Paused from, boolean carryOn) {
		this.running = true;
		this.cancelled = false;
		++this.run;
		this.saidInRun.clear();
		if (!project.equals(this.project) || !carryOn) {
			this.message = null;
		}
		this.project = project;
		this.stage = from.stage();
		this.attempt = from.attempt();
		this.outcome = Outcome.RUNNING;
		this.status = from.failed();
		this.runStarted = System.currentTimeMillis();
		this.stageStarted = this.runStarted;
		this.tryStarted = this.runStarted;
		// Pressed on, such as Try again once what was asked in AWS is done, so the
		// web window given for it is the AI's again
		this.live.handBack();
	}

	/**
	 * <p>
	 * Cancels the release of a project, going back to prototyping.
	 * <p>
	 * A run under way has its AI's turn ended. A paused run goes back at once.
	 *
	 * @param folder  Folder of the project.
	 * @param project Project.
	 * @return {@link Status#CANCELLING} once cancelling, else why not.
	 */
	public Status cancel(Path folder, String project) {
		Runnable run;
		synchronized (this) {
			if (this.running) {
				if (!project.equals(this.project)) {
					return Status.NOT_RELEASING;
				} else if (!this.cancelled) {
					this.cancelled = true;
					this.outcome = Outcome.CANCELLING;
					this.notifyAll();
				}
			} else {
				Reached reached;
				try {
					Git git = new Git(folder);
					reached = git.isRepository() ? reached(git) : null;
				} catch (Git.GitException ex) {
					return Status.FAILED;
				}
				// From final review, or after it, the code made again cleanly is kept
				boolean inReview = (reached != null) && (reached.stage() == Stage.REVIEW);
				boolean reviewed = inReview || ((reached != null) && (reached.stage() == Stage.GOING_LIVE));
				Paused paused = (reached == null) ? null : paused(folder);
				if ((reached == null) || (inReview && (paused == null))) {
					return Status.NOT_RELEASING;
				}
				Stage stage = inReview ? paused.stage() : reached.stage();
				this.running = true;
				this.cancelled = true;
				++this.run;
				this.project = project;
				this.stage = stage;
				this.attempt = 0;
				this.outcome = Outcome.CANCELLING;
				this.status = null;
				String id = reached.id();
				run = () -> {
					this.live.endInvestigation();
					Git git = new Git(folder);
					try {
						if (reviewed) {
							this.takeBack(git, folder, id);
						} else {
							this.goBack(git, folder, id);
						}
						this.finish(folder, Outcome.CANCELLED, stage, null);
					} catch (Git.GitException | IOException | RuntimeException ex) {
						System.err.println("The release could not go back: " + ex.getMessage());
						this.finish(folder, Outcome.WENT_BACK, stage, FAILED);
					} finally {
						this.started();
					}
				};
				this.executor.execute(run);
				return Status.CANCELLING;
			}
		}
		this.ai.cancel();
		return Status.CANCELLING;
	}

	/**
	 * Indicates whether the person cancelled the run under way.
	 */
	private synchronized boolean isCancelled() {
		return this.cancelled;
	}

	/**
	 * Waits for a busy provider, unless the person cancels.
	 */
	private synchronized void waitWhileBusy() throws InterruptedException {
		long until = System.nanoTime() + this.busyWait.toNanos();
		long left;
		while (!this.cancelled && ((left = until - System.nanoTime()) > 0)) {
			this.wait(Math.max(1, left / 1_000_000));
		}
	}

	/**
	 * Has the AI do the security stage's one follow up, naming only the findings
	 * to fix. A busy provider is waited for, and asked once more.
	 */
	private Turn followUpTurn(String project, String id, int attempt) throws InterruptedException {
		String instruction = followUpInstruction(id, this.followUp);
		this.progress(Stage.SECURITY, attempt, NOT_FIXED);
		Turn turn = this.ai.turn(project, instruction, this.activity);
		this.said(turn.said());
		if (ReleaseAi.SILENT.equals(turn.reason()) && !this.isCancelled()) {
			this.progress(Stage.SECURITY, attempt, ReleaseAi.SILENT);
			turn = this.ai.turn(project, instruction + " " + CARRY_ON, this.activity);
			this.said(turn.said());
		} else if (BUSY.equals(turn.reason()) && !this.isCancelled()) {
			this.progress(Stage.SECURITY, attempt, BUSY);
			this.waitWhileBusy();
			if (this.isCancelled()) {
				return turn;
			}
			this.progress(Stage.SECURITY, attempt, NOT_FIXED);
			turn = this.ai.turn(project, instruction + " " + CARRY_ON, this.activity);
			this.said(turn.said());
		}
		return turn;
	}

	/**
	 * Pauses as OfficeAssistant itself failed, the AI first telling the person
	 * what went wrong, changing nothing. Try again carries on from the stage, once
	 * OfficeAssistant is started again, newer.
	 */
	private Tried faulted(Path folder, String project, String id, Stage stage, int attempt, String status)
			throws IOException, InterruptedException {
		this.doing(null);
		Turn told = this.ai.turn(project, faultInstruction(id, stage, status, this.schemaMessage), this.activity);
		this.said(told.said());
		if (this.pause(folder, new Paused(stage, attempt, status, OFFICEASSISTANT_FAULT))) {
			return new Tried(false, true, status);
		}
		return new Tried(false, false, status);
	}

	/**
	 * Obtains the instruction for the AI to tell the person OfficeAssistant
	 * itself failed.
	 *
	 * @param id      Identifier of the change.
	 * @param stage   {@link Stage} checked.
	 * @param status  Status found, as {@link #isFault(Stage, String)}.
	 * @param message What the check said, or <code>null</code>.
	 * @return Instruction.
	 */
	static String faultInstruction(String id, Stage stage, String status, String message) {
		return "Release the change " + id + ": Office Assistant itself failed checking the " + stage.id()
				+ " stage, as " + why(status, null) + ((message != null) ? ". It said: " + message : "")
				+ ". This is a fault in Office Assistant, not in the change, so changing the code can not mend it."
				+ " Change no file. Look into it as far as you can without changing anything, then tell the person,"
				+ " in two or three plain sentences, what went wrong, that it is not their change, and that a"
				+ " newer Office Assistant may mend it.";
	}

	/**
	 * Obtains the instruction for the security stage's one follow up.
	 *
	 * @param id       Identifier of the change.
	 * @param findings Findings to fix, each its severity, what it is, and
	 *                 where.
	 * @return Instruction.
	 */
	static String followUpInstruction(String id, List<String> findings) {
		return "Release the change " + id + ": the security stage's follow up. Fix only these findings, without"
				+ " looking for more:\n" + String.join("\n", findings) + "\nThen mark each of your own fixed in `"
				+ Change.CHANGES + "/" + id + "/" + SECURITY_FILE + "`, naming the test that repeats its attack,"
				+ " and use check until it passes. Never change or remove a test already there. " + NARRATE;
	}

	/**
	 * Has the AI do a turn. A busy provider is waited for, and asked once more.
	 */
	private Turn turn(String project, Stage stage, String id, String failed, int attempt, boolean carryOn)
			throws InterruptedException {
		Turn turn = this.ai.turn(project, this.instructionOf(stage, id, failed, carryOn), this.activity);
		this.said(turn.said());
		if (ReleaseAi.SILENT.equals(turn.reason()) && !this.isCancelled()) {
			// The progress shows it is asked again, having gone quiet
			this.progress(stage, attempt, ReleaseAi.SILENT);
			turn = this.ai.turn(project, this.instructionOf(stage, id, failed, true), this.activity);
			this.said(turn.said());
		} else if (BUSY.equals(turn.reason()) && !this.isCancelled()) {
			// The progress shows it waits for the busy provider
			this.progress(stage, attempt, BUSY);
			this.waitWhileBusy();
			if (this.isCancelled()) {
				return turn;
			}
			this.progress(stage, attempt, failed);
			turn = this.ai.turn(project, this.instructionOf(stage, id, failed, true), this.activity);
			this.said(turn.said());
		}
		return turn;
	}

	/**
	 * Tells the AI the attacks missing, so it makes only them, as the rest were
	 * made and are kept.
	 *
	 * @param missing Attacks missing, each an endpoint and who to attack it as.
	 * @return Sentences to end the instruction.
	 */
	static String onlyMissing(List<String> missing) {
		return "Everything else was attacked, so do not attack it again. Make only the attacks missing, and add them to"
				+ " those already in `" + SECURITY_FILE + "`, keeping the rest of it. Should one find an issue, fix it as"
				+ " above. The attacks missing: " + String.join("; ", missing) + ".";
	}

	/**
	 * Obtains the instruction of a turn.
	 */
	private String instructionOf(Stage stage, String id, String failed, boolean carryOn) {
		String instruction = instruction(stage, id, failed, carryOn, this.settings.followUp());
		List<String> missing = this.missingAttacks;
		if (NOT_ATTACKED.equals(failed) && !missing.isEmpty()) {
			return instruction + " " + onlyMissing(missing);
		}
		String message = this.schemaMessage;
		// The first try has no failure, as a list of statuses can not hold one
		return ((message != null) && (failed != null) && SCHEMA_STATUSES.contains(failed)) ? instruction + " " + message
				: instruction;
	}

	/**
	 * Pauses the run, keeping where it carries on in {@link #PAUSE_FILE}.
	 *
	 * @return <code>false</code> if the person cancelled, so it did not pause.
	 */
	private boolean pause(Path folder, Paused paused) throws IOException {
		Path work = folder.resolve(WORK_FOLDER);
		Files.createDirectories(work);
		Map<String, Object> pause = new LinkedHashMap<>();
		pause.put("version", PAUSE_VERSION);
		pause.put("stage", paused.stage().id());
		pause.put("attempt", paused.attempt());
		pause.put("failed", paused.failed());
		pause.put("reason", paused.reason());
		Files.writeString(work.resolve(PAUSE_FILE), mapper.writeValueAsString(pause), StandardCharsets.UTF_8);
		synchronized (this) {
			if (this.cancelled) {
				Files.deleteIfExists(work.resolve(PAUSE_FILE));
				return false;
			}
			this.running = false;
			this.outcome = Outcome.PAUSED;
			this.stage = paused.stage();
			this.attempt = paused.attempt();
			this.status = paused.reason();
			return true;
		}
	}

	/**
	 * Starts the application for the person again.
	 */
	private void started() {
		try {
			this.after.run();
		} catch (RuntimeException ex) {
			System.err.println("The application could not be started after the release");
		}
	}

	/**
	 * Notes the try of a stage under way.
	 */
	private synchronized void progress(Stage stage, int attempt, String failed) {
		if ((stage != this.stage) || (attempt != this.attempt)) {
			// A new try, so shown afresh
			this.tryStarted = System.currentTimeMillis();
			this.doing = null;
		}
		if (stage != this.stage) {
			this.stageStarted = this.tryStarted;
		}
		this.stage = stage;
		this.attempt = attempt;
		this.status = failed;
	}

	/**
	 * Going live's steps after the release pipeline is set up, in order: keeping
	 * the code, then the pipeline's run starting, checking its version, and
	 * deploying the application.
	 */
	private static final List<String> GOING_LIVE_STEPS = List.of(KEEPING_CODE, DEPLOY_STARTING, DEPLOY_VERSION,
			DEPLOY_APPLICATION);

	/**
	 * Parts of the application AWS has made in the run being followed, or
	 * <code>null</code> when none is told.
	 */
	private Parts deploying = null;

	/**
	 * Notes how many of the application's parts AWS has made. Not told, such as
	 * its log not being read this once, the last told stays.
	 */
	private synchronized void deploying(Parts parts) {
		if (parts != null) {
			this.deploying = parts;
		}
	}

	/**
	 * Parts of the release pipeline set up as going live, so its steps after
	 * follow on from them, as one count.
	 */
	private int setUpParts = 0;

	/**
	 * Notes what is being done in this try. Going live's steps are counted as
	 * one: the parts of the release pipeline set up, then each of
	 * {@link #GOING_LIVE_STEPS}.
	 */
	private synchronized void doing(String doing) {
		if (SETTING_UP.equals(doing) && !SETTING_UP.equals(this.doing)) {
			this.setUpParts = 0;
		}
		// Only going live's, as keeping the code also takes the release branch as it starts
		int step = ((doing == null) || (this.stage != Stage.GOING_LIVE)) ? -1 : GOING_LIVE_STEPS.indexOf(doing);
		if (step >= 0) {
			Parts at = new Parts(this.setUpParts + step, this.setUpParts + GOING_LIVE_STEPS.size());
			if ((this.parts == null) || (this.parts.of() != at.of()) || (this.parts.done() <= at.done())) {
				this.parts = at; // never back, should the pipeline say an earlier step again
			}
		} else if (!java.util.Objects.equals(doing, this.doing)) {
			this.parts = null; // the parts were of what was done before
		}
		this.doing = doing;
	}

	/**
	 * Notes how many parts of the release pipeline are set up, counted with
	 * going live's steps after it. Set up again once its code was found deleted,
	 * the count stays at keeping the code, so it never goes back.
	 */
	private synchronized void parts(int done, int of) {
		if (SETTING_UP.equals(this.doing)) {
			this.setUpParts = of;
			this.parts = new Parts(done, of + GOING_LIVE_STEPS.size());
		}
	}

	/**
	 * Notes what the AI says during its turn. What it says follows what it did,
	 * so it is no longer doing that.
	 */
	private synchronized void saying(String said) {
		if ((said != null) && !said.isBlank()) {
			this.saidInTurn = true;
			this.doing = null;
			this.record(said);
		}
	}

	/**
	 * Notes what the AI last said as its turn ended, shown only if it said
	 * nothing along the way, as it is then what it said last.
	 */
	private synchronized void said(String said) {
		boolean isShown = this.saidInTurn;
		this.saidInTurn = false; // the turn ended
		if ((said != null) && !said.isBlank()) {
			if (isShown) {
				this.message = said;
			} else {
				this.record(said);
			}
		}
	}

	/**
	 * Records what the AI said, in order.
	 */
	private void record(String said) {
		this.message = said;
		if (this.saidInRun.size() < MAX_SAID) {
			this.saidInRun.add(said.strip());
		}
	}

	/**
	 * Ends the run, the MCP server serving prototyping again first, so a
	 * conversation started once the page sees the end builds without tests.
	 */
	private void finish(Path folder, Outcome outcome, Stage stage, String status) {
		this.serve(folder, false);
		// The release is over, so the web window given for it is the AI's again
		this.live.handBack();
		this.ended(outcome, stage, status);
		this.keepEnded(folder);
	}

	/**
	 * File, in the project's Git folder so never committed, keeping how the
	 * latest release ended, such as why it went back, so OfficeAssistant
	 * started again still says so, until the next release starts.
	 */
	static final String ENDED_FILE = "officeassistant-release.json";

	/**
	 * Outcomes of a release kept once it ends.
	 */
	private static final java.util.Set<Outcome> KEPT = java.util.EnumSet.of(Outcome.WENT_BACK, Outcome.CANCELLED,
			Outcome.LIVE);

	/**
	 * Keeps how the latest release ended, or forgets it when it ended otherwise.
	 */
	private void keepEnded(Path folder) {
		Path file = folder.resolve(".git").resolve(ENDED_FILE);
		try {
			View ended = this.current();
			if (!KEPT.contains(this.outcome)) {
				Files.deleteIfExists(file);
				return;
			}
			Map<String, Object> kept = new LinkedHashMap<>();
			kept.put("run", ended.run());
			kept.put("outcome", this.outcome.name());
			kept.put("stage", ended.stage());
			kept.put("status", ended.status());
			kept.put("message", ended.message());
			Files.writeString(file, mapper.writeValueAsString(kept), StandardCharsets.UTF_8);
		} catch (IOException | RuntimeException ex) {
			System.err.println("How the release ended could not be kept: " + ex.getMessage());
		}
	}

	/**
	 * Takes up how the latest release ended, as OfficeAssistant starts again
	 * having forgotten it.
	 *
	 * @return <code>true</code> if taken up.
	 */
	private boolean takeUpEnded(Path folder, String project) {
		Path file = folder.resolve(".git").resolve(ENDED_FILE);
		if (!Files.isRegularFile(file)) {
			return false;
		}
		try {
			JsonNode kept = mapper.readTree(Files.readString(file, StandardCharsets.UTF_8));
			Stage stage = Stage.of(kept.path("stage").asString(null));
			Outcome outcome = KEPT.stream().filter((each) -> each.name().equals(kept.path("outcome").asString(null)))
					.findFirst().orElse(null);
			if ((stage == null) || (outcome == null)) {
				return false;
			}
			this.project = project;
			this.run = Math.max(this.run, kept.path("run").asInt(0));
			this.outcome = outcome;
			this.stage = stage;
			this.attempt = 0;
			this.status = kept.path("status").asString(null);
			this.message = kept.path("message").asString(null);
			return true;
		} catch (IOException | RuntimeException ex) {
			return false;
		}
	}

	/**
	 * Forgets how the release before ended, as another starts.
	 */
	private static void forgetEnded(Path folder) {
		try {
			Files.deleteIfExists(folder.resolve(".git").resolve(ENDED_FILE));
		} catch (IOException ex) {
			// Kept, but a release under way is said in its place
		}
	}

	/**
	 * Has the MCP server serve releasing, or prototyping.
	 */
	private void serve(Path folder, boolean isReleasing) {
		try {
			this.tools.serve(folder, isReleasing);
		} catch (RuntimeException ex) {
			System.err.println("OfficeBuild's MCP server could not be started again");
		}
	}

	/**
	 * Starts the application for the AI to attack. Should it not start, the AI
	 * runs it itself, as it does when it builds.
	 */
	private void run(Path folder) {
		try {
			this.tools.run(folder);
		} catch (RuntimeException ex) {
			System.err.println("The application could not be started to attack it");
		}
	}

	/**
	 * Notes the run ended.
	 */
	private synchronized void ended(Outcome outcome, Stage stage, String status) {
		this.running = false;
		this.outcome = outcome;
		this.stage = stage;
		this.attempt = 0;
		this.status = status;
		if ((stage != Stage.GOING_LIVE) || !ADVISABLE.contains(outcome)) {
			// Going live ended, so its advice does
			this.ai.endAdvice();
		}
	}

	/**
	 * Outcomes of going live where the person may ask for advice.
	 */
	static final java.util.Set<Outcome> ADVISABLE = java.util.EnumSet.of(Outcome.RUNNING, Outcome.PAUSED,
			Outcome.NEEDS_AWS);

	/**
	 * Status: advice is asked for only while going live.
	 */
	public static final String NOT_GOING_LIVE = "not_going_live";

	/**
	 * Status: the AI is still advising, so is asked again once it answers.
	 */
	public static final String ADVISING = "advising";

	/**
	 * Whether the AI is advising the person.
	 */
	private boolean advising = false;

	/**
	 * <p>
	 * Asks the AI for advice while going live, such as how to sign in to AWS or
	 * what a pause means. It answers in one conversation for the whole of going
	 * live, shown with what it says along the way. Nothing it says changes the
	 * release, which carries on or waits as before.
	 *
	 * @param project Project being released.
	 * @param asked   What the person asked, typed or spoken.
	 * @return <code>null</code> once asked, else {@link #NOT_GOING_LIVE} or
	 *         {@link #ADVISING}.
	 */
	public String advise(String project, String asked) {
		String instruction;
		synchronized (this) {
			if (!project.equals(this.project) || (this.stage != Stage.GOING_LIVE)
					|| !ADVISABLE.contains(this.outcome)) {
				return NOT_GOING_LIVE;
			} else if (this.advising) {
				return ADVISING;
			}
			this.advising = true;
			instruction = adviceInstruction(asked, this.outcome.name().toLowerCase(Locale.ROOT), this.status,
					(this.outcome == Outcome.RUNNING) ? this.doing : null);
		}
		Activity shown = new Activity() {

			private boolean said = false;

			@Override
			public void tool(String name) {
				// The release's own work is shown, not the advice's
			}

			@Override
			public void said(String text) {
				if ((text != null) && !text.isBlank()) {
					this.said = true;
					synchronized (Release.this) {
						Release.this.record(text);
					}
				}
			}
		};
		Thread advising = new Thread(() -> {
			try {
				Turn turn = this.ai.advise(project, instruction, shown);
				synchronized (this) {
					if ((turn.said() != null) && !turn.said().isBlank()
							&& !this.saidInRun.contains(turn.said().strip())) {
						this.record(turn.said());
					} else if ((turn.reason() != null) && ((turn.said() == null) || turn.said().isBlank())) {
						this.record(ADVICE_FAILED);
					}
				}
			} finally {
				synchronized (this) {
					this.advising = false;
				}
			}
		}, "Advising the person");
		advising.setDaemon(true);
		advising.start();
		return null;
	}

	/**
	 * Shown when the AI could not answer, such as being signed out.
	 */
	static final String ADVICE_FAILED = "Your AI could not answer just now. Ask again in a moment.";

	/**
	 * Obtains the instruction asking the AI for advice while going live.
	 *
	 * @param asked   What the person asked.
	 * @param outcome How going live is, such as <code>paused</code>.
	 * @param status  Its fixed status, or <code>null</code>.
	 * @param doing   What it is doing, or <code>null</code>.
	 * @return Instruction.
	 */
	static String adviceInstruction(String asked, String outcome, String status, String doing) {
		return "The person asks for your advice while their change goes live, in their AWS account. Going live is "
				+ outcome + ((status != null) ? ", with the status " + status : "")
				+ ((doing != null) ? ", doing " + doing : "") + ". It carries on or waits by itself, and nothing"
				+ " you say changes it. Answer them in plain words, as they may know nothing of AWS. To see what they"
				+ " see, use the tools named web.aws_window_ for the AWS window, where they sign in as the account's"
				+ " root user, and web.browser_snapshot and web.browser_take_screenshot for the web window, where"
				+ " they sign in as their administrator. Look around their account yourself with the tools named"
				+ " web.aws_console_, rather than asking them to. Change nothing in the project, and nothing in AWS:"
				+ " tell them step by step what to do, and in which window. They ask:\n" + asked.strip();
	}

	/**
	 * <p>
	 * Runs the release, from a stage, or carrying on from where it paused.
	 * <p>
	 * From the tests stage, it runs to final review, where it waits for the
	 * person. From the security stage, it goes live once passed. Going back
	 * before final review leaves the change as it was tried. Going back after
	 * it keeps the change made again cleanly, with the person's fixes.
	 */
	private void release(Path folder, String project, String id, Paused from, boolean carryOn) {
		Git git = new Git(folder);
		Stage stage = from.stage();
		boolean paused = false;
		this.serve(folder, true);
		try {
			git.ignore(WORK_FOLDER + "/");
			Files.deleteIfExists(folder.resolve(WORK_FOLDER).resolve(PAUSE_FILE));
			if ((stage == Stage.TESTS) && !carryOn && !git.isClean()) {
				// Kept, so going back leaves what was tried as it was
				git.commitAll("Keep what was tried of the change " + id + " before its release",
						this.author(Person.OFFICEASSISTANT));
			}
			Held held = this.held;
			if ((stage == Stage.TESTS) && !carryOn && (held != null) && (pipeline(git) != null)) {
				// Released in place of another, so what its release applied is kept on main
				this.keepApplied(folder, git, KEPT_RELEASE, held.id());
			}
			String taken = ((stage == Stage.TESTS) && !carryOn) ? this.takeKeptMainInto(folder, git, id) : null;
			if (taken != null) {
				// Moved on in a way that is joined in prototyping first, or can not be
				this.finish(folder, Outcome.WENT_BACK, Stage.TESTS, taken);
				return;
			}
			if ((stage == Stage.TESTS) && !carryOn) {
				String locked = this.lock(folder, git, id);
				if (locked != null) {
					// Taken by another meanwhile, or changed since the person was shown it
					this.finish(folder, Outcome.WENT_BACK, Stage.TESTS, locked);
					return;
				}
				// What is live, read from AWS itself before anything is written, so the
				// AI is told which migrations it must keep, and the change checked
				this.doing(READING_LIVE);
				this.readHistory(git, folder);
				this.doing(null);
			}
			for (; (stage != Stage.REVIEW) && (stage != Stage.GOING_LIVE)
					&& (stage != Stage.READY); stage = Stage.values()[stage.ordinal() + 1]) {
				boolean first = (stage == from.stage());
				Tried tried = this.tryStage(folder, git, project, id, stage, first ? from.attempt() : 1,
						first ? from.failed() : null, carryOn && first);
				if (tried.paused()) {
					paused = true;
					return;
				}
				if (this.isCancelled()) {
					this.back(git, folder, id, stage);
					this.finish(folder, Outcome.CANCELLED, stage, null);
					return;
				}
				if (!tried.passed()) {
					this.back(git, folder, id, stage);
					this.finish(folder, Outcome.WENT_BACK, stage, tried.status());
					return;
				}
			}
			if (stage == Stage.REVIEW) {
				// Made again cleanly, so the person tries it in final review
				this.finish(folder, Outcome.READY, Stage.REVIEW, null);
				return;
			}
			// Approved by the person, then secured, so it goes live
			boolean first = (stage == from.stage());
			Tried tried = this.goLive(folder, git, project, id, first ? from.attempt() : 1,
					first ? from.failed() : null, (first && carryOn) ? from.reason() : null);
			if (tried == null) {
				// Waiting for the person to connect to AWS, or choose the Region
				return;
			}
			if (tried.paused()) {
				paused = true;
				return;
			}
			if (this.isCancelled()) {
				this.back(git, folder, id, stage);
				this.finish(folder, Outcome.CANCELLED, stage, null);
				return;
			}
			if (!tried.passed()) {
				this.back(git, folder, id, stage);
				this.finish(folder, Outcome.WENT_BACK, stage, tried.status());
				return;
			}
			this.finish(folder, Outcome.LIVE, Stage.READY, null);
		} catch (Git.GitException | IOException | RuntimeException | InterruptedException ex) {
			System.err.println("The release could not be run: " + ex.getMessage());
			try {
				this.back(git, folder, id, stage);
			} catch (Git.GitException | IOException | RuntimeException goingBack) {
				System.err.println("The release could not go back: " + goingBack.getMessage());
			}
			this.finish(folder, Outcome.WENT_BACK, stage, FAILED);
		} finally {
			if (!paused) {
				// Kept only for the security stage, so not added to while prototyping
				try {
					Files.deleteIfExists(folder.resolve(WORK_FOLDER).resolve(REQUESTS_FILE));
				} catch (IOException ex) {
					System.err.println("The requests recorded could not be removed: " + ex.getMessage());
				}
				this.started();
			}
		}
	}

	/**
	 * <p>
	 * Checks final review's fixes. Too many lines changed since the change was
	 * made again cleanly goes back to prototyping at once. Otherwise every test
	 * runs again, with the quality checks. The security stage comes after
	 * final review, so it is not run here. Passing, the person is back in final
	 * review. Failing, or cancelled, it goes back to prototyping, with the
	 * change made again cleanly and its fixes, so nothing is lost.
	 */
	private void review(Path folder, String project, String id, Paused from, boolean carryOn) {
		Git git = new Git(folder);
		boolean paused = false;
		this.serve(folder, true);
		try {
			git.ignore(WORK_FOLDER + "/");
			Files.deleteIfExists(folder.resolve(WORK_FOLDER).resolve(PAUSE_FILE));
			if (!carryOn && (this.fixLines(git) > this.settings.reviewFixLines())) {
				// Too much is not right, so it is got right before releasing again
				this.takeBack(git, folder, id);
				this.finish(folder, Outcome.WENT_BACK, Stage.REVIEW, TOO_MANY_FIXES);
				return;
			}
			Tried tried = this.tryStage(folder, git, project, id, Stage.REVIEW, from.attempt(), from.failed(),
					carryOn);
			if (tried.paused()) {
				paused = true;
				return;
			}
			if (this.isReviewEnded(git, folder, id, Stage.REVIEW, tried)) {
				this.passedReview(git, folder, id);
			}
		} catch (Git.GitException | IOException | RuntimeException | InterruptedException ex) {
			System.err.println("The fixes could not be checked: " + ex.getMessage());
			try {
				this.takeBack(git, folder, id);
			} catch (Git.GitException | IOException | RuntimeException goingBack) {
				System.err.println("The release could not go back: " + goingBack.getMessage());
			}
			this.finish(folder, Outcome.WENT_BACK, Stage.REVIEW, FAILED);
		} finally {
			if (!paused) {
				this.started();
			}
		}
	}

	/**
	 * Goes back to prototyping should a stage of final review not pass, or be
	 * cancelled.
	 *
	 * @return <code>true</code> when the stage passed, so the review goes on.
	 */
	private boolean isReviewEnded(Git git, Path folder, String id, Stage stage, Tried tried)
			throws Git.GitException, IOException {
		if (this.isCancelled()) {
			this.takeBack(git, folder, id);
			this.finish(folder, Outcome.CANCELLED, stage, null);
			return false;
		}
		if (!tried.passed()) {
			this.takeBack(git, folder, id);
			this.finish(folder, Outcome.WENT_BACK, stage, tried.status());
			return false;
		}
		return true;
	}

	/**
	 * Final review's fixes passed, so the person is back in final review, with
	 * the commit marking them checked.
	 */
	private void passedReview(Git git, Path folder, String id) throws Git.GitException, IOException {
		git.commitAll(commitMessage(Stage.REVIEW, id) + "\n\n" + TRAILER + ": " + Stage.REVIEW.id(),
				this.author(this.provider.get()));
		if (RELEASE_TAKEN.equals(this.keepRelease(folder, git, id))) {
			this.back(git, folder, id, Stage.REVIEW);
			this.finish(folder, Outcome.WENT_BACK, Stage.REVIEW, RELEASE_TAKEN);
			return;
		}
		this.finish(folder, Outcome.READY, Stage.REVIEW, null);
	}

	/**
	 * Goes back to prototyping from a stage: before final review, as the change
	 * was tried; from final review on, with the change made again cleanly and
	 * its fixes.
	 */
	private void back(Git git, Path folder, String id, Stage stage) throws Git.GitException, IOException {
		if ((stage == Stage.GOING_LIVE) || (pipeline(git) != null)) {
			// Not released, so the release branch is let go, for another to take,
			// keeping on main the migrations it applied to the database, there first
			if (stage == Stage.GOING_LIVE) {
				this.keepApplied(folder, git, Change.RELEASE_BRANCH, id);
			}
			this.letGo(folder, git, id, stage == Stage.GOING_LIVE);
		}
		if ((stage == Stage.REVIEW) || (stage == Stage.SECURITY) || (stage == Stage.GOING_LIVE)
				|| (stage == Stage.READY)) {
			this.takeBack(git, folder, id);
		} else {
			this.goBack(git, folder, id);
		}
	}

	/**
	 * <p>
	 * Tries going live, up to {@link #TRIES} times in all: {@link Git#MAIN},
	 * then the release branch, are pushed to where the code is kept in the
	 * person's AWS account, and a run of the release pipeline there is started
	 * naming the release branch's commit, as a push starts none. Its run is
	 * followed until it ends. A failed deploy is a try, and the next try runs
	 * the pipeline again. Once live, the release branch is merged into
	 * {@link Git#MAIN}, which is pushed, so {@link Git#MAIN} only ever holds what
	 * went live, and the release branch is removed. Not live,
	 * {@link Git#MAIN} never held it, so nothing is undone.
	 * <p>
	 * The first time, the release pipeline is set up with the person's full
	 * sign in, as an older one is upgraded, with nothing asked, as it costs
	 * little, and where the code is kept is committed on {@link Git#MAIN} in
	 * {@link #PIPELINE_FILE}. One that can not be set up pauses while the AI
	 * looks into why.
	 * <p>
	 * It waits first for the person to connect to AWS, and the first time to
	 * choose the Region. The AWS session ending during a try pauses, so the
	 * person connects again, and the next try carries on.
	 *
	 * @param carriedOn Why it paused, when carried on, such as
	 *                  {@link #SET_UP_FAILED} once the person changed what was
	 *                  needed in AWS, or <code>null</code>.
	 * @return {@link Tried}, or <code>null</code> when waiting for the person.
	 */
	private Tried goLive(Path folder, Git git, String project, String id, int from, String failed, String carriedOn)
			throws Git.GitException, IOException, InterruptedException {
		String needs = this.needs(git);
		if (needs != null) {
			if (NOT_CONNECTED.equals(needs)) {
				// The person signs in, or makes an account, and nothing more
				this.live.connect();
			}
			this.finish(folder, Outcome.NEEDS_AWS, Stage.GOING_LIVE, needs);
			return null;
		}
		String releaseBranch = Change.RELEASE_BRANCH;
		if (releaseBranch.equals(git.branch()) && !git.isClean()) {
			git.commitAll("Keep what was tried of the change " + id + " before going live",
					this.author(Person.OFFICEASSISTANT));
		}
		String status = failed;
		this.progress(Stage.GOING_LIVE, from, status);

		// The account checked the first time, as once live it took the application
		if (!git.trailers(TRAILER, Git.MAIN).contains(Stage.GOING_LIVE.id())) {
			this.doing(CHECKING_ACCOUNT);
			String account = this.live.checkAccount();
			if (account != null) {
				this.live.showAccount(account);
				this.guide(project, accountInstruction(account));
				return this.waitFor(folder, from, status, account);
			}

			// The running budget asked for once, so never forced on the person
			if (!Files.isRegularFile(budgetAskedFile(folder)) && this.live.isBudgetNeeded()) {
				Files.writeString(budgetAskedFile(folder), "");
				return this.waitFor(folder, from, status, BUDGET_NEEDED);
			}
		}

		// The domain chosen first, as a plug in set up next names the address
		this.doing(CHECKING_DOMAIN);
		Live.Domain domain = this.live.domain(folder, null, false);
		if (NOT_CONNECTED.equals(domain.status())) {
			return this.waitFor(folder, from, status, NOT_CONNECTED);
		} else if (DOMAIN_NOT_CHOSEN.equals(domain.status()) || isDomainAsked(folder)) {
			this.guide(project, DOMAIN_INSTRUCTION);
			return this.waitFor(folder, from, status, DOMAIN_NEEDED);
		} else if (!DOMAIN_READY.equals(domain.status()) && !DOMAIN_CLOUDFRONT.equals(domain.status())) {
			// The hosting keeps AWS's own address should none be kept
			System.err.println("The domain could not be read: " + domain.status());
		}

		// Each service outside AWS given the address told it, once it changed
		if (Files.isRegularFile(movedFile(folder))) {
			if (DOMAIN_READY.equals(domain.status()) && !ADDRESS_CHANGED.equals(carriedOn)) {
				List<String> services = this.live.servicesGiven(folder, domain.address());
				if (!services.isEmpty()) {
					this.guide(project, addressInstruction(domain.address(), services));
					return this.waitFor(folder, from, status, ADDRESS_CHANGED);
				}
			}
			Files.deleteIfExists(movedFile(folder));
		}

		// Each service outside AWS set up, its secret straight into AWS
		this.doing(CHECKING_SECRETS);
		Live.Secrets secrets = this.live.secrets(folder);
		if (NOT_CONNECTED.equals(secrets.status())) {
			return this.waitFor(folder, from, status, NOT_CONNECTED);
		} else if (!READ.equals(secrets.status())) {
			// The deploy itself refuses should one be missing
			System.err.println("Which secrets are in AWS could not be read: " + secrets.status());
		}
		keepSecretsNeeded(folder, READ.equals(secrets.status()) ? secrets.missing() : List.of());
		if (READ.equals(secrets.status()) && !secrets.missing().isEmpty()) {
			this.guide(project, secretsInstruction(secrets.missing()));
			return this.waitFor(folder, from, status, SECRETS_NEEDED);
		}

		// The release pipeline, made now, runs main as kept by itself
		boolean isPipelineMade = false;

		// The release pipeline, set up or upgraded with nothing asked, as it costs
		// little, or again once the person changed what the AI found was needed
		this.doing(SETTING_UP);
		if (SET_UP_FAILED.equals(carriedOn) || IN_AWS.equals(carriedOn)) {
			this.live.endInvestigation();
		}
		Live.Operations read = this.live.operations(folder);
		String operations = read.status();
		Live.Pipeline pipeline = read.pipeline();
		if (NOT_CONNECTED.equals(operations) || OPERATIONS_NEWER.equals(operations)) {
			return this.waitFor(folder, from, status, operations);
		} else if (OPERATIONS_NONE.equals(operations) || OPERATIONS_OLDER.equals(operations)) {
			isPipelineMade = OPERATIONS_NONE.equals(operations);
			Live.SetUp setUp = this.live.setUp(folder, this::parts);
			if (NOT_CONNECTED.equals(setUp.status()) || OPERATIONS_NEWER.equals(setUp.status())) {
				return this.waitFor(folder, from, status, setUp.status());
			} else if (!SET_UP.equals(setUp.status())) {
				return this.investigate(folder, project, id, from, status, setUp.failure());
			}
			pipeline = setUp.pipeline();
		} else if (!OPERATIONS_CURRENT.equals(operations)) {
			// Not read, such as the person deleting it in AWS, which releasing again
			// can not mend, so looked into as a set up that failed
			return this.investigate(folder, project, id, from, status, read.failure());
		}

		// Where the code is kept, on main, so the code goes with it
		this.commitPipeline(git, pipeline);

		// Tried again once the person changed what failed the deploy, so runs again,
		// unless the pipeline was made again, as it then runs by itself
		boolean isRunAgain = IN_AWS.equals(carriedOn) && !isPipelineMade;
		for (int attempt = from; attempt <= TRIES; attempt++) {
			if (this.isCancelled()) {
				break;
			}
			this.progress(Stage.GOING_LIVE, attempt, status);

			this.doing(KEEPING_CODE);
			Live.Answer pushed;
			if (!FETCHED.equals(this.live.fetch(folder))) {
				// main first to a repository with none, as its first branch is its
				// default, which is never deleted
				pushed = this.live.push(folder, Git.MAIN);
				if (CODE_GONE.equals(pushed.status())) {
					// Deleted in AWS, so made again, then kept from this computer
					Live.SetUp setUp = this.live.setUp(folder, this::parts);
					pushed = SET_UP.equals(setUp.status()) ? this.live.push(folder, Git.MAIN)
							: new Live.Answer(setUp.status(), null);
				}
				if (PUSHED.equals(pushed.status())) {
					pushed = this.keepLock(folder, git, id);
				}
			} else {
				// The lock first, then main, only while main in AWS is the main this
				// release started from, so main moves only under the lock
				pushed = this.keepLock(folder, git, id);
				if (PUSHED.equals(pushed.status())) {
					pushed = git.holds(KEPT_MAIN, Git.MAIN) ? this.live.push(folder, Git.MAIN)
							: new Live.Answer(PUSH_REJECTED, null);
					if (PUSH_REJECTED.equals(pushed.status())) {
						// Another change went live meanwhile, having taken the release branch
						return new Tried(false, false, RELEASE_TAKEN);
					}
				}
			}
			if (RELEASE_TAKEN.equals(pushed.status())) {
				// Taken by another change's release, as the person chose there
				return new Tried(false, false, RELEASE_TAKEN);
			}
			if (!PUSHED.equals(pushed.status())) {
				status = NOT_CONNECTED.equals(pushed.status()) ? NOT_CONNECTED : PUSH_FAILED;
				if (this.isPausedToConnect(folder, attempt, status)) {
					return new Tried(false, true, status);
				} else if (PUSH_FAILED.equals(status)) {
					String reason = this.lookInto(folder, project, id, attempt, status, null);
					if (IN_AWS.equals(reason)) {
						return this.waitFor(folder, attempt, status, IN_AWS);
					} else if (IN_CHANGE.equals(reason)) {
						break;
					}
				}
				continue;
			}

			// Read from AWS again and checked under the release branch, as another
			// may have released since
			this.readHistory(git, folder);
			String schema = this.schema(git, folder);
			if (isFault(Stage.GOING_LIVE, schema)) {
				return this.faulted(folder, project, id, Stage.GOING_LIVE, attempt, schema);
			} else if (schema != null) {
				return new Tried(false, false, schema);
			}

			// Deployed by the pipeline, in a run started here, as a push starts none
			Live.Run run = this.follow(folder, git.commit(releaseBranch), isRunAgain, isPipelineMade);
			if (!NOT_CONNECTED.equals(run.run())) {
				// What the run applied, so the next check starts from it
				this.readHistory(git, folder);
			}
			if (RUN_SUCCEEDED.equals(run.run())) {
				this.wentLive(folder, git, id);
				return new Tried(true, false, PASSED);
			}
			if (NOT_CONNECTED.equals(run.run())) {
				status = NOT_CONNECTED;
				if (this.isPausedToConnect(folder, attempt, status)) {
					return new Tried(false, true, status);
				}
				continue;
			}
			status = IMAGE_NOT_FOUND.equals(run.run()) ? IMAGE_NOT_FOUND : DEPLOY_FAILED;
			isRunAgain = true;
			isPipelineMade = false;
			String reason = this.lookInto(folder, project, id, attempt, status, run.action());
			if (IN_AWS.equals(reason)) {
				// Runs again once carried on
				return this.waitFor(folder, attempt, status, IN_AWS);
			} else if (IN_CHANGE.equals(reason)) {
				break;
			}
		}

		// Not live, and main never held it, so nothing is undone
		return new Tried(false, false, status);
	}

	/**
	 * Commits {@link #PIPELINE_FILE} onto {@link Git#MAIN} when new or changed,
	 * without leaving the release branch, so it is kept with the code.
	 *
	 * @param pipeline {@link Live.Pipeline}, or <code>null</code> when not
	 *                 known, so kept as it was.
	 */
	private void commitPipeline(Git git, Live.Pipeline pipeline) throws Git.GitException, IOException {
		if (pipeline == null) {
			return;
		}
		Map<String, Object> content = new LinkedHashMap<>();
		content.put("version", 1);
		content.put("region", pipeline.region());
		content.put("repository", pipeline.repository());
		content.put("operations", pipeline.version());
		String written = mapper.writeValueAsString(content) + "\n";
		if (written.equals(git.read(Git.MAIN, PIPELINE_FILE))) {
			return;
		}
		Path file = Files.createTempFile("officeassistant-pipeline", ".json");
		try {
			Files.writeString(file, written, StandardCharsets.UTF_8);
			git.commitOnto(Git.MAIN, PIPELINE_FILE, file, "Keep the code and its release pipeline in "
					+ pipeline.region(), this.author(Person.OFFICEASSISTANT));
		} finally {
			Files.deleteIfExists(file);
		}
	}

	/**
	 * Reads {@link #PIPELINE_FILE} on {@link Git#MAIN}.
	 *
	 * @param git {@link Git} of the project.
	 * @return {@link Live.Pipeline}, or <code>null</code> when the code is not
	 *         kept in AWS.
	 */
	public static Live.Pipeline pipeline(Git git) {
		String content = git.read(Git.MAIN, PIPELINE_FILE);
		if ((content == null) || content.isBlank()) {
			return null;
		}
		try {
			JsonNode pipeline = mapper.readTree(content);
			if (pipeline.path("version").asInt(-1) != 1) {
				return null;
			}
			String region = pipeline.path("region").asString("");
			String repository = pipeline.path("repository").asString("");
			int version = pipeline.path("operations").asInt(0);
			return (region.isBlank() || repository.isBlank() || (version < 1)) ? null
					: new Live.Pipeline(region, repository, version);
		} catch (RuntimeException ex) {
			return null;
		}
	}

	/**
	 * Has the AI guide the person at a pause that needs them in AWS, in the
	 * conversation of advice, so asking for more follows on.
	 */
	private void guide(String project, String instruction) {
		if (!this.isCancelled()) {
			this.doing(GUIDING);
			Turn turn = this.ai.advise(project, instruction, this.activity);
			this.said(turn.said());
		}
	}

	/**
	 * Obtains the file saying the person was asked for their running budget.
	 */
	private static Path budgetAskedFile(Path folder) {
		return folder.resolve(".git").resolve("officeassistant-budget-asked");
	}

	/**
	 * Obtains the file saying the person asked to change where the live
	 * application is found, so its next release asks again. It is in the
	 * project's Git folder, as going back clears {@link #WORK_FOLDER}.
	 */
	private static Path domainAskedFile(Path folder) {
		return folder.resolve(".git").resolve("officeassistant-domain-asked");
	}

	/**
	 * Obtains the file saying where the live application is found was changed,
	 * so the services given its address are still to be told.
	 */
	private static Path movedFile(Path folder) {
		return folder.resolve(".git").resolve("officeassistant-address-moved");
	}

	/**
	 * Indicates whether the next release asks again where the application is
	 * found.
	 *
	 * @param folder Folder of the project.
	 * @return <code>true</code> if the person asked to change it.
	 */
	public static boolean isDomainAsked(Path folder) {
		return Files.isRegularFile(domainAskedFile(folder));
	}

	/**
	 * Has the next release ask again where the live application is found, or no
	 * longer.
	 *
	 * @param folder  Folder of the project.
	 * @param isAsked Whether to ask.
	 * @return <code>false</code> when the application is not live, as its first
	 *         release asks anyway.
	 * @throws IOException If fails to keep it.
	 */
	public static boolean askDomain(Path folder, boolean isAsked) throws IOException {
		if (!isAsked) {
			Files.deleteIfExists(domainAskedFile(folder));
			return true;
		} else if (deployed(folder) == null) {
			return false;
		}
		Files.writeString(domainAskedFile(folder), "");
		return true;
	}

	/**
	 * Obtains the instruction to guide the person through giving each service
	 * outside AWS the application's new address.
	 *
	 * @param address  New address.
	 * @param services Component of each service.
	 * @return Instruction.
	 */
	static String addressInstruction(String address, List<String> services) {
		return "Going live paused, as the person changed where their application is found to " + address
				+ ", and services outside AWS were given its address before: " + String.join(", ", services)
				+ ". For each, read how it is set up with the tool describe_component, and its values with"
				+ " component_values. Guide the person in plain words, step by step, through adding the new address in"
				+ " the service's console in the web window, where they sign in themselves. They keep the address"
				+ " already there beside it, as people use it until this release is live, and change no secret. Then"
				+ " they press Continue release on Office Assistant's page. Change nothing in the project, and nothing"
				+ " in AWS. " + NARRATE;
	}

	/**
	 * Instruction to help the person choose where their application is found.
	 */
	static final String DOMAIN_INSTRUCTION = "Going live paused, at the first release or as the person asked to change it, for them to choose where"
			+ " their application is found on the internet, before anything else is set up, as services such as"
			+ " Google's sign in name its address. Office Assistant's page offers three choices: buy a domain through"
			+ " AWS, which costs a yearly fee AWS shows before they buy it in the AWS window; use a domain they"
			+ " already have, whose name servers they then set where they bought it, which can take hours to take"
			+ " effect; or keep the address AWS gives, which costs nothing and can be changed later. Already live, they may"
			+ " also keep the address it has. Explain the choices"
			+ " in plain words and help them decide, such as the name to choose. They choose on the page, then press"
			+ " Continue release. If you told them before, say it briefly. Change nothing in the project, and nothing"
			+ " in AWS. " + NARRATE;

	/**
	 * Chooses the domain the application is published at, while going live is
	 * paused for it, and commits it with the code.
	 *
	 * @param folder Folder of the project.
	 * @param choice <code>buy</code>, <code>bring</code>, <code>none</code>
	 *               for AWS's own address, or {@link #KEEP_DOMAIN} for the one it
	 *               has.
	 * @param domain Domain to buy or bring, else ignored.
	 * @return {@link Live.Domain}, {@link #NOT_NEEDED} as its status when not
	 *         paused for it.
	 */
	public Live.Domain chooseDomain(Path folder, String choice, String domain) {
		Live.Domain none = new Live.Domain(NOT_NEEDED, null, null, List.of());
		try {
			Paused paused = paused(folder);
			if ((paused == null) || (paused.stage() != Stage.GOING_LIVE) || !DOMAIN_NEEDED.equals(paused.reason())) {
				return none;
			}
			if (KEEP_DOMAIN.equals(choice)) {
				Live.Domain kept = this.live.domain(folder, null, false);
				if (DOMAIN_NOT_CHOSEN.equals(kept.status())) {
					return new Live.Domain(NOT_VALID, null, null, List.of()); // none to keep
				}
				askDomain(folder, false);
				return kept;
			}
			Git git = new Git(folder);
			boolean isNone = "none".equals(choice);
			if (!isNone && !"buy".equals(choice) && !"bring".equals(choice)) {
				return new Live.Domain(NOT_VALID, null, null, List.of());
			}
			String given = isNone ? "none" : ((domain == null) ? "" : domain.trim());
			if (given.isEmpty()) {
				return new Live.Domain(NOT_VALID, null, null, List.of());
			}
			Live.Domain chosen = this.live.domain(folder, given, "bring".equals(choice));
			if (DOMAIN_NOT_BOUGHT.equals(chosen.status())) {
				this.live.showDomainPurchase(chosen.domain());
			} else if (DOMAIN_READY.equals(chosen.status()) || DOMAIN_CLOUDFRONT.equals(chosen.status())) {
				if (!git.isClean()) {
					git.commitAll(DOMAIN_READY.equals(chosen.status()) ? "Publish at " + chosen.address()
							: "Publish at the address AWS gives", this.author(Person.OFFICEASSISTANT));
					if (isDomainAsked(folder)) {
						Files.writeString(movedFile(folder), "");
					}
				}
				askDomain(folder, false);
			}
			return chosen;
		} catch (IOException | Git.GitException ex) {
			System.err.println("The domain could not be chosen: " + ex.getMessage());
			return new Live.Domain(FAILED, null, null, List.of());
		}
	}

	/**
	 * Obtains the instruction to guide the person through setting up each
	 * service outside AWS whose secret is missing.
	 *
	 * @param missing Each {@link Live.Need} missing.
	 * @return Instruction.
	 */
	static String secretsInstruction(List<Live.Need> missing) {
		StringBuilder needs = new StringBuilder();
		for (Live.Need need : missing) {
			needs.append(" ").append(need.component()).append("'s ").append(need.id()).append(", ")
					.append(need.kind()).append(": ").append(need.description()).append(".");
		}
		return "Going live paused, as the application needs a secret from a service outside AWS, set up for real only"
				+ " now that it goes live. Missing from the person's AWS account:" + needs + " For each, read how it is"
				+ " set up with the tool describe_component, and the values it needs, such as the redirect address,"
				+ " with component_values. Guide the person in plain words, step by step, through the service's"
				+ " console in the web window, where they sign in and agree to its terms themselves. They type each"
				+ " secret, or give each file, on Office Assistant's page, which saves it straight to their AWS"
				+ " account. Never ask them for a secret, nor to tell you one, and never read one in the window. Once"
				+ " all are given they press Continue release. If you told them before, say it briefly. Change"
				+ " nothing in the project, and nothing in AWS. " + NARRATE;
	}

	/**
	 * Keeps which secrets going live needs, by name only, for the page.
	 */
	private static void keepSecretsNeeded(Path folder, List<Live.Need> missing) throws IOException {
		Path file = folder.resolve(WORK_FOLDER).resolve(SECRETS_FILE);
		if (missing.isEmpty()) {
			Files.deleteIfExists(file);
			return;
		}
		Files.createDirectories(file.getParent());
		List<Map<String, Object>> needs = new ArrayList<>();
		for (Live.Need need : missing) {
			Map<String, Object> kept = new LinkedHashMap<>();
			kept.put("component", need.component());
			kept.put("id", need.id());
			kept.put("kind", need.kind());
			kept.put("description", need.description());
			needs.add(kept);
		}
		Map<String, Object> kept = new LinkedHashMap<>();
		kept.put("version", 1);
		kept.put("needs", needs);
		Files.writeString(file, mapper.writeValueAsString(kept), StandardCharsets.UTF_8);
	}

	/**
	 * Obtains which secrets going live is paused for.
	 *
	 * @param folder Folder of the project.
	 * @return Each {@link Live.Need}, none when none are needed.
	 */
	public static List<Live.Need> secretsNeeded(Path folder) {
		Path file = folder.resolve(WORK_FOLDER).resolve(SECRETS_FILE);
		List<Live.Need> needs = new ArrayList<>();
		try {
			if (Files.isRegularFile(file)) {
				for (tools.jackson.databind.JsonNode need : mapper.readTree(Files.readString(file)).path("needs")) {
					needs.add(new Live.Need(need.path("component").asString(), need.path("id").asString(),
							need.path("kind").asString(), need.path("description").asString()));
				}
			}
		} catch (IOException | RuntimeException ex) {
			System.err.println("Which secrets are needed could not be read: " + ex.getMessage());
		}
		return needs;
	}

	/**
	 * Saves a secret, or file, the person gave on OfficeAssistant's page
	 * straight to their AWS account, while going live is paused for it. Never
	 * written down here, nor seen by the AI. Once saved it is no longer listed
	 * as needed, so the page shows what is left.
	 *
	 * @param folder    Folder of the project.
	 * @param component Component needing it.
	 * @param need      Id of the need.
	 * @param secret    Secret typed, or <code>null</code> for a file.
	 * @param file      Bytes of the file given, or <code>null</code> for a
	 *                  secret.
	 * @return {@link Live.Saved}, {@link #NOT_NEEDED} as its status when not
	 *         asked for.
	 */
	public Live.Saved provideSecret(Path folder, String component, String need, String secret, byte[] file) {
		List<Live.Need> needs = secretsNeeded(folder);
		Live.Need asked = needs.stream()
				.filter((each) -> each.component().equals(component) && each.id().equals(need)).findFirst()
				.orElse(null);
		if (asked == null) {
			return new Live.Saved(NOT_NEEDED, null);
		}
		boolean isFile = "file".equals(asked.kind());
		if (isFile ? ((file == null) || (file.length == 0)) : ((secret == null) || secret.isBlank())) {
			return new Live.Saved(NOT_VALID, isFile ? "No file was given" : "Nothing was typed");
		}

		// A file only for as long as it is read, readable by this person alone
		Path given = null;
		try {
			if (isFile) {
				given = Files.createTempFile("officeassistant-", ".given",
						java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
								java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
				Files.write(given, file);
			}
			Live.Saved saved = this.live.provideSecret(folder, component, need, isFile ? null : secret, given);
			if (SAVED.equals(saved.status())) {
				List<Live.Need> left = new ArrayList<>(needs);
				left.remove(asked);
				keepSecretsNeeded(folder, left);
			}
			return saved;
		} catch (IOException | UnsupportedOperationException ex) {
			System.err.println("The secret could not be saved: " + ex.getMessage());
			return new Live.Saved(FAILED, null);
		} finally {
			if (given != null) {
				try {
					Files.deleteIfExists(given);
				} catch (IOException ex) {
					System.err.println("The file given could not be removed: " + ex.getMessage());
				}
			}
		}
	}

	/**
	 * Obtains the instruction to guide the person at a pause for their AWS
	 * account.
	 *
	 * @param account {@link #FREE_ACCOUNT_PLAN} or {@link #NO_FREE_PLAN_LEFT}.
	 * @return Instruction.
	 */
	static String accountInstruction(String account) {
		String why = FREE_ACCOUNT_PLAN.equals(account)
				? "the person's AWS account is on AWS's Free plan, so the application can not go live yet. They move it"
						+ " to the Paid plan in Billing and Cost Management, with Upgrade plan, which only the account's"
						+ " root user may do, so Office Assistant opened the AWS window there, where they sign in with the"
						+ " email address they made the account with. Upgrading costs nothing by itself, and any credits"
						+ " are kept. See the AWS window with the tools named web.aws_window_."
				: "the person's AWS account already has 3 applications on CloudFront's free price plan, the most AWS"
						+ " allows. They remove one they no longer need, in CloudFront, which Office Assistant opened in"
						+ " the web window, where they are signed in as their administrator. Look at their"
						+ " distributions yourself with the tools named web.aws_console_, to say which are which.";
		return "Going live paused, as " + why + " Tell them in plain words, step by step, what to do, and that once"
				+ " done they press Continue release on Office Assistant's page. If you told them before, say it"
				+ " briefly. Change nothing in the project, and nothing in AWS. " + NARRATE;
	}

	/**
	 * A push or deploy failed, so the AI looks into why, in its read only
	 * console, and writes its reason in {@link #GOING_LIVE_FILE}.
	 *
	 * @return {@link #IN_AWS}, {@link #IN_CHANGE}, {@link #HICCUP}, or
	 *         <code>null</code> when not known.
	 */
	private String lookInto(Path folder, String project, String id, int attempt, String status, String action)
			throws IOException {
		if (this.isCancelled()) {
			return null;
		}
		this.doing(LOOKING_INTO);
		Path file = folder.resolve(WORK_FOLDER).resolve(GOING_LIVE_FILE);
		Files.deleteIfExists(file);
		boolean isConsole = INVESTIGATING.equals(this.live.lookInto(folder));
		try {
			Turn turn = this.ai.advise(project, lookIntoInstruction(id, attempt, status, action, isConsole),
					this.activity);
			this.said(turn.said());
			String reason = Files.exists(file)
					? mapper.readTree(Files.readString(file)).path("reason").asString("")
					: "";
			reason = Set.of(IN_AWS, IN_CHANGE, HICCUP).contains(reason) ? reason : null;
			if (!IN_AWS.equals(reason)) {
				// Kept open only while the person changes what the AI found
				this.live.endInvestigation();
			}
			return reason;
		} catch (Exception ex) {
			this.live.endInvestigation();
			return null;
		} finally {
			Files.deleteIfExists(file);
		}
	}

	/**
	 * Obtains the instruction to look into why a push or deploy failed.
	 *
	 * @param id        Identifier of the change.
	 * @param attempt   Try that failed.
	 * @param status    {@link #PUSH_FAILED}, {@link #DEPLOY_FAILED} or
	 *                  {@link #IMAGE_NOT_FOUND}.
	 * @param action    The release pipeline's action that failed, or
	 *                  <code>null</code>.
	 * @param isConsole Whether the AI's AWS console is there.
	 * @return Instruction.
	 */
	static String lookIntoInstruction(String id, int attempt, String status, String action, boolean isConsole) {
		String what = PUSH_FAILED.equals(status)
				? "Keeping the code in the person's AWS account, in CodeCommit, failed"
				: "The release pipeline's run in the person's AWS account failed"
						+ ((action != null) ? ", at its action " + action : "")
						+ (IMAGE_NOT_FOUND.equals(status) ? ", as the build image of its version was not found" : "");
		return "Release the change " + id + ": going live. " + what + ", on try " + attempt + " of " + TRIES + ".\n"
				+ (isConsole
						? "Look into why with the tools named web.aws_console_, your own AWS console, signed in read"
								+ " only, such as the pipeline's run and its build's log."
						: "Your AWS console is not there, so decide from what you know.")
				+ " " + KEEP_CODE + " " + SPEND_LIMIT + " " + SNAPSHOT_BUILD_IMAGE + " Change nothing in the project, apart from the file below, and nothing in AWS. Then write the file "
				+ WORK_FOLDER + "/" + GOING_LIVE_FILE + " in the project, holding {\"reason\":\"<reason>\"}, the"
				+ " reason being " + IN_AWS + " when something in the person's AWS account must change, telling them"
				+ " in plain words, step by step, what to change in the web window, where they are signed in as their"
				+ " administrator, and that they then press Try again; " + IN_CHANGE + " when the change itself is at"
				+ " fault, such as the application failing to start in AWS, saying what, so it goes back to be fixed;"
				+ " or " + HICCUP + " when trying again may work, such as AWS being busy, or when you can not tell. "
				+ NARRATE;
	}

	/**
	 * Guards the person's code and data while the AI looks into AWS: its read only
	 * sign in can not decrypt, so it never takes a key it is denied for one lost,
	 * and it never has the person delete where their code or data is kept.
	 */
	static final String KEEP_CODE = "Your console's role is denied decrypting, so you can not see the code or data,"
			+ " and an error that a key can not be used is that, never a lost key. Never tell the person to delete"
			+ " the CodeCommit repository, or anything else holding their code or data, as it may be kept nowhere"
			+ " else.";

	/**
	 * An account from AWS's new sign up may have a spend limit, which OfficeAssistant
	 * can not read, that stops new resources launching close to it and pauses
	 * the project at it, so the AI asks OfficeBuild's <code>costs</code>, and
	 * names it as a likely reason.
	 */
	static final String SPEND_LIMIT = "Ask the tool costs: billing_page means the account is from AWS's new sign"
			+ " up, where the person may have set a spend limit on AWS's Billing page, at the address costs gives,"
			+ " which you can not see. Close to its limit AWS may stop new resources launching, and at its limit"
			+ " pauses the whole project. So when AWS refused making something, or what was made is paused, with no"
			+ " other reason found, name the spend limit as a likely reason, telling the person to look at it there"
			+ " and raise it if spending is close to it.";

	/**
	 * A package of OfficeFloor's own, in a development version, not found while
	 * the pipeline builds, is its build image being older than the project, only
	 * ever while OfficeAssistant is developed, as published versions are fetched.
	 */
	static final String SNAPSHOT_BUILD_IMAGE = "A package of OfficeFloor's own, named @officefloor/ or"
			+ " net.officefloor, in a version ending -SNAPSHOT, not found while building, is never the change"
			+ " or the platform's version: the release pipeline's build image holds such packages, and is older"
			+ " than the project. It happens only while Office Assistant itself is developed. The reason is "
			+ IN_AWS + ", telling the person to push the build image again, with build-image/push.sh and the"
			+ " Region, in OfficeBuild, then press Try again.";

	/**
	 * The release pipeline could not be set up, so the AI looks into why, in the
	 * AWS console window signed in read only, and tells the person what to
	 * change in their own AWS window. Going live then waits for the person to try
	 * again, before a try is used.
	 */
	private Tried investigate(Path folder, String project, String id, int attempt, String status, String failure)
			throws IOException {
		this.doing(INVESTIGATING);
		String looking = this.live.investigate(folder);
		if (!this.isCancelled()) {
			Turn turn = this.ai.advise(project, investigateInstruction(id, failure, INVESTIGATING.equals(looking)),
					this.activity);
			this.said(turn.said());
		}
		Tried tried = this.waitFor(folder, attempt, status, SET_UP_FAILED);
		if (!tried.paused()) {
			this.live.endInvestigation();
		}
		return tried;
	}

	/**
	 * Obtains the instruction to look into why the release pipeline could not be
	 * set up.
	 *
	 * @param id        Identifier of the change.
	 * @param failure   Why, as AWS says, or <code>null</code> if not known.
	 * @param isConsole Whether the AI's AWS console is there.
	 * @return Instruction.
	 */
	static String investigateInstruction(String id, String failure, boolean isConsole) {
		String why = ((failure == null) || failure.isBlank()) ? "AWS gave no reason."
				: "AWS says:\n" + failure.strip();
		return "Release the change " + id + ": going live. Setting up the release pipeline in the person's AWS"
				+ " account failed, so look into why with the person. " + why + "\n"
				+ (isConsole
						? "Look in the account with the tools named web.aws_console_, your own AWS console, signed in"
								+ " read only, which opens at the release pipeline's stack. Look wherever you need,"
								+ " such as the stack's events and what it names."
						: "Your AWS console is not there, so work it out from what AWS says.")
				+ " " + KEEP_CODE + " " + SPEND_LIMIT + " You can change nothing in AWS, and change nothing in the project. Then tell the person, in plain"
				+ " words and step by step, what to change in the web window, which Office Assistant opened at the"
				+ " same stack, where they are signed in as their administrator, and that once done they press Try again on Office Assistant's page. If nothing in"
				+ " AWS needs changing, such as AWS being busy, tell them to press Try again. " + NARRATE;
	}

	/**
	 * Pauses going live for the person, before a try is used, keeping where it
	 * carries on. Not connected opens AWS's sign in.
	 *
	 * @param reason Why, such as {@link #SET_UP_FAILED}.
	 * @return {@link Tried}, paused, else as cancelled.
	 */
	private Tried waitFor(Path folder, int attempt, String status, String reason) throws IOException {
		if (!this.pause(folder, new Paused(Stage.GOING_LIVE, attempt, status, reason))) {
			return new Tried(false, false, status);
		}
		if (NOT_CONNECTED.equals(reason)) {
			this.live.connect();
		}
		return new Tried(false, true, reason);
	}

	/**
	 * How often the release pipeline's run is read.
	 */
	private volatile Duration runPoll = Duration.ofSeconds(5);

	/**
	 * How long a push may take to start the release pipeline, before it is
	 * started by OfficeAssistant.
	 */
	private volatile Duration runStartWait = Duration.ofMinutes(1);

	/**
	 * Longest a run is followed, before it is taken as failed.
	 */
	static final Duration RUN_LONGEST = Duration.ofMinutes(45);

	/**
	 * Sets how the release pipeline's run is followed, so tests need not wait.
	 *
	 * @param poll      How often it is read.
	 * @param startWait How long a push may take to start it.
	 * @return <code>this</code>.
	 */
	Release following(Duration poll, Duration startWait) {
		this.runPoll = poll;
		this.runStartWait = startWait;
		return this;
	}

	/**
	 * Follows the release pipeline's run of a commit until it ends, showing
	 * what it is doing. Nothing starts a run on a push, so one is started here,
	 * unless there is one of the commit already.
	 *
	 * @param isRunAgain     Whether to start a run at once, as the last failed.
	 * @param isPipelineMade Whether the pipeline was just made, which runs by
	 *                       itself, so a run is started only if it does not.
	 * @return {@link Live.Run} as it ended.
	 */
	private Live.Run follow(Path folder, String commit, boolean isRunAgain, boolean isPipelineMade)
			throws InterruptedException {
		synchronized (this) {
			this.deploying = null; // of the run before
		}
		this.doing(DEPLOY_STARTING);
		long started = System.nanoTime();
		boolean isStarted = false;
		if (isRunAgain) {
			Live.Run run = this.live.run(folder, commit, true);
			if (NOT_CONNECTED.equals(run.run())) {
				return run;
			}
			isStarted = true;
		}
		Duration startWait = isPipelineMade ? this.runStartWait : Duration.ZERO;
		for (;;) {
			Live.Run run = this.live.run(folder, commit, false);
			Duration taken = Duration.ofNanos(System.nanoTime() - started);
			if (RUN_RUNNING.equals(run.run())) {
				this.deploying(run.parts());
				this.doing(ACTION_CHECK_VERSION.equals(run.action()) ? DEPLOY_VERSION
						: ACTION_DEPLOY.equals(run.action()) ? DEPLOY_APPLICATION : DEPLOY_STARTING);
			} else if (RUN_NONE.equals(run.run())) {
				if (!isStarted && (taken.compareTo(startWait) >= 0)) {
					Live.Run start = this.live.run(folder, commit, true);
					if (NOT_CONNECTED.equals(start.run())) {
						return start;
					}
					isStarted = true;
					continue;
				}
			} else {
				return run;
			}
			if (taken.compareTo(RUN_LONGEST) >= 0) {
				return new Live.Run(FAILED, null);
			}
			Thread.sleep(this.runPoll.toMillis());
		}
	}

	/**
	 * Gone live, so the release branch is merged into {@link Git#MAIN}, which
	 * then only ever holds what went live, with where it is live, and kept in
	 * AWS. The release branch is then removed, here and where the code is
	 * kept, and whether the first administrator is needed found, the first
	 * time. Run again after a restart part way, each step is done only once.
	 */
	private void wentLive(Path folder, Git git, String id) throws Git.GitException, IOException {
		String releaseBranch = Change.RELEASE_BRANCH;
		if (!Git.MAIN.equals(git.branch())) {
			git.switchTo(Git.MAIN);
		}
		if (git.hasBranch(releaseBranch) && !git.holds(releaseBranch, Git.MAIN)) {
			git.merge(releaseBranch, "Go live with the change " + id + "\n\n" + TRAILER + ": "
					+ Stage.GOING_LIVE.id(), this.author(Person.OFFICEASSISTANT));
		}
		Path administrator = folder.resolve(WORK_FOLDER).resolve(ADMINISTRATOR_FILE);
		Deployed known = deployed(folder);
		// Asked again once the ways of signing in change, as an administrator may
		// no longer be able to sign in, such as when signing in by password goes
		List<String> ways = this.wayIds(folder);
		boolean isAsked = isAdministratorAsked(administrator, known, ways);
		Live.Answer deployed = this.live.deployed(folder, isAsked);
		if (DEPLOYED.equals(deployed.status())) {
			if (isAsked) {
				administratorNeeded(folder, deployed.isAdministratorNeeded(), ways);
			}
		} else {
			System.err.println("What was deployed could not be read: " + deployed.status());
		}
		// What is live, for prototyping, as the migrations read once the run ended
		commitLive(git, DEPLOYED.equals(deployed.status()) ? deployed.address() : null, appliedRead(folder),
				this.author(Person.OFFICEASSISTANT));
		// main kept in AWS before the release branch is let go, so no release
		// goes live without this change. Not able to, both are kept once able.
		this.letGo(folder, git, id, true);
		if (git.hasBranch(releaseBranch)) {
			git.deleteBranch(releaseBranch);
		}
	}

	/**
	 * <p>
	 * Takes in {@link Git#MAIN} as kept in the person's AWS account, where an
	 * upgrade, or the person on another computer, may have moved it on. Moved
	 * on from what is here, {@link Git#MAIN} here is moved to it. Both moved on,
	 * it is merged in, committed under OfficeAssistant.
	 * <p>
	 * Not connected, or nothing kept yet, {@link Git#MAIN} is left as it is.
	 *
	 * @param folder Folder of the project.
	 * @return {@link #FETCHED} once taken in, {@link #MAIN_CONFLICT} when it
	 *         could not be merged, leaving it as it was, else why it was not
	 *         fetched, such as {@link #NOT_CONNECTED}.
	 * @throws Git.GitException If Git fails.
	 */
	String takeKeptMain(Path folder) throws Git.GitException {
		String fetched = this.live.fetch(folder);
		if (!FETCHED.equals(fetched)) {
			return fetched;
		}
		Git git = new Git(folder);
		if (git.holds(KEPT_MAIN, Git.MAIN)) {
			return FETCHED; // nothing new
		}
		boolean isOnMain = Git.MAIN.equals(git.branch());
		if (git.holds(Git.MAIN, KEPT_MAIN)) {
			if (isOnMain) {
				git.resetTo(KEPT_MAIN);
			} else {
				git.forward(Git.MAIN, KEPT_MAIN);
			}
			return FETCHED;
		}
		String on = git.branch();
		if (!isOnMain) {
			git.switchTo(Git.MAIN);
		}
		try {
			git.merge(KEPT_MAIN, "Take in main as kept in AWS", this.author(Person.OFFICEASSISTANT));
		} catch (Git.GitException ex) {
			return MAIN_CONFLICT;
		} finally {
			if (!isOnMain) {
				git.switchTo(on);
			}
		}
		return FETCHED;
	}

	/**
	 * Takes in {@link Git#MAIN} as kept in the person's AWS account before a
	 * change starts, as {@link #takeKeptMain(Path)}, so the change starts from
	 * it. Anything that stops it leaves {@link Git#MAIN} as it is.
	 *
	 * @param folder Folder of the project, on {@link Git#MAIN}.
	 */
	public void pullMain(Path folder) {
		try {
			String status = this.takeKeptMain(folder);
			if (!FETCHED.equals(status) && !NOT_FOUND.equals(status) && !NOT_SET_UP.equals(status)) {
				System.err.println("main as kept in AWS was not taken in: " + status);
			}
		} catch (Git.GitException | RuntimeException ex) {
			System.err.println("main as kept in AWS was not taken in: " + ex.getMessage());
		}
	}

	/**
	 * Whether what went live is being taken into the prototype, so nothing
	 * else changes the project meanwhile.
	 */
	private volatile boolean syncing = false;

	/**
	 * What Release waits for while what went live is taken into the prototype.
	 */
	public static final String TAKING_IN = "taking_in";

	/**
	 * Indicates whether what went live is being taken into the prototype, so
	 * the page waits to offer Release.
	 *
	 * @return <code>true</code> while it is taken in.
	 */
	public boolean isSyncing() {
		return this.syncing;
	}

	/**
	 * Projects whose prototype took in what went live since OfficeAssistant
	 * started.
	 */
	private final java.util.Set<Path> synced = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * When each project was last looked at to take in what went live, as it is
	 * asked each time the page reads the projects.
	 */
	private final Map<Path, Long> syncLooked = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * When each project was last looked at to let go of a release branch this
	 * computer could not let go before.
	 */
	private final Map<Path, Long> letGoLooked = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * How often a project is looked at to take in what went live.
	 */
	private volatile Duration syncEvery = Duration.ofSeconds(30);

	/**
	 * Sets how often a project is looked at to take in what went live, so
	 * tests need not wait.
	 *
	 * @param every How often.
	 * @return <code>this</code>.
	 */
	Release syncingEvery(Duration every) {
		this.syncEvery = every;
		return this;
	}

	/**
	 * <p>
	 * Takes in what went live, by anyone, into the change being prototyped,
	 * once after OfficeAssistant starts, as soon as AWS is connected, so the
	 * person tries their change with it. Asked often, it does nothing until
	 * then.
	 * <p>
	 * Only a project whose code is kept in AWS, being prototyped, not being
	 * released, nor joining, and while no AI turn is under way. {@link Git#MAIN}
	 * here only moves forward, as switching branches would lose what is not
	 * committed. Merged cleanly, the application is started again with it.
	 * Conflicting, the merge is left open, so the AI joins them, as when the
	 * release starts.
	 *
	 * @param folder Folder of the project worked on, or <code>null</code>.
	 * @param isBusy Whether an AI turn is under way.
	 */
	public void syncPrototype(Path folder, java.util.function.BooleanSupplier isBusy) {
		if ((folder != null) && !this.running && this.live.isKnownConnected()
				&& Files.exists(letGoFile(folder))) {
			// A release branch this computer could not let go, let go once connected
			long now = System.nanoTime();
			Long looked = this.letGoLooked.get(folder);
			if ((looked == null) || ((now - looked) >= this.syncEvery.toNanos())) {
				this.letGoLooked.put(folder, now);
				this.executor.execute(() -> this.letGoLeft(folder, new Git(folder)));
			}
		}
		if ((folder == null) || this.synced.contains(folder) || !this.live.isKnownConnected()
				|| isBusy.getAsBoolean()) {
			return;
		}
		long now = System.nanoTime();
		Long looked = this.syncLooked.get(folder);
		if ((looked != null) && ((now - looked) < this.syncEvery.toNanos())) {
			return;
		}
		this.syncLooked.put(folder, now);
		synchronized (this) {
			if (this.running || this.syncing || !this.isPrototypeToSync(folder)) {
				return;
			}
			this.synced.add(folder);
			this.syncing = true;
		}
		this.executor.execute(() -> {
			try {
				this.takeInto(folder, isBusy);
			} finally {
				this.syncing = false;
			}
		});
	}

	/**
	 * Indicates whether a project is being prototyped, with its code kept in
	 * AWS, and nothing joining.
	 */
	private boolean isPrototypeToSync(Path folder) {
		Git git = new Git(folder);
		try {
			return git.isRepository() && (pipeline(git) != null) && (reached(git) == null)
					&& (Change.changeId(git.branch()) != null) && !git.isMerging();
		} catch (Git.GitException ex) {
			return false;
		}
	}

	/**
	 * Takes what went live into the prototype.
	 */
	private void takeInto(Path folder, java.util.function.BooleanSupplier isBusy) {
		Git git = new Git(folder);
		try {
			String fetched = this.live.fetch(folder);
			if (FETCHED.equals(fetched) && !git.holds(KEPT_MAIN, Git.MAIN)) {
				if (!git.holds(Git.MAIN, KEPT_MAIN)) {
					// Both moved on, so joined as the release starts, where nothing is lost
					System.err.println("main as kept in AWS and here both moved on, so is taken in at release");
					return;
				}
				git.forward(Git.MAIN, KEPT_MAIN);
			}
			String changeBranch = git.branch();
			if ((Change.changeId(changeBranch) == null) || git.holds(Git.MAIN, changeBranch)) {
				return;
			}
			if (isBusy.getAsBoolean()) {
				// Taken in next time it is asked
				this.synced.remove(folder);
				return;
			}
			if (git.mergeLeavingConflicts(Git.MAIN, "Take in main, which moved on while the change "
					+ Change.changeId(changeBranch) + " was made", this.author(Person.OFFICEASSISTANT))) {
				// The person tries their change with what went live
				this.started();
			}
		} catch (Git.GitException | RuntimeException ex) {
			System.err.println("What went live was not taken into the prototype: " + ex.getMessage());
		}
	}

	/**
	 * Keeps the prototype's branch where the code is kept, once its code is
	 * kept in AWS and AWS is connected, so it is not only on this computer.
	 * Kept in the background, never stopping the person, and tried again with
	 * the next prompt should it fail.
	 *
	 * @param folder Folder of the project.
	 */
	public void pushPrototype(Path folder) {
		Git git = new Git(folder);
		String branch;
		try {
			branch = git.branch();
			if ((Change.changeId(branch) == null) || (pipeline(git) == null) || !this.live.isConnected()) {
				return;
			}
		} catch (Git.GitException ex) {
			return;
		}
		this.executor.execute(() -> {
			Live.Answer pushed = this.live.pushPrototype(folder, branch);
			if (!PUSHED.equals(pushed.status())) {
				System.err.println("The prototype could not be kept in AWS: " + pushed.status());
			}
		});
	}

	/**
	 * Finds whether another change's release holds the release branch, where
	 * the code is kept in the person's AWS account.
	 *
	 * @return {@link Held}, or <code>null</code> when free, or held by this
	 *         change, which carries on with it, or when it can not be told,
	 *         as each push of the release checks again.
	 */
	private Held heldBy(Path folder, Git git, Lock lock) {
		String holder = lock.holder();
		String summary = null;
		try {
			JsonNode release = mapper.readTree(git.read(KEPT_RELEASE,
					Change.CHANGES + "/" + holder + "/" + RELEASE_FILE));
			if (isSummary(release)) {
				summary = release.path("summary").asString();
			}
		} catch (RuntimeException ex) {
			// No summary yet
		}
		String person = null;
		String started = null;
		String stage = null;
		try {
			// Who started it, and when, as its first commit says
			String first = git.commitWith(Change.RELEASE_CHANGE, List.of(holder), false, KEPT_RELEASE);
			if (first != null) {
				Git.Made made = git.made(first);
				person = made.name();
				started = made.when();
				List<String> passed = git.trailers(TRAILER, first + ".." + KEPT_RELEASE);
				Stage last = passed.isEmpty() ? null : Stage.of(passed.get(0));
				stage = (last == null) ? Stage.TESTS.id()
						: (last.ordinal() + 1 < Stage.values().length) ? Stage.values()[last.ordinal() + 1].id()
								: last.id();
			}
		} catch (Git.GitException ex) {
			// Not known, so not shown
		}
		boolean isDeploying = false;
		try {
			isDeploying = RUN_RUNNING.equals(this.live.run(folder, lock.commit(), false).run());
		} catch (RuntimeException ex) {
			// Not known, so taken as not deploying
		}
		return new Held(holder, summary, isDeploying, lock.commit(), person, started, stage);
	}

	/**
	 * What is kept of the release branch in AWS, as read just now.
	 *
	 * @param status {@link #FETCHED}, {@link #NOT_FOUND} or {@link #NOT_SET_UP}
	 *               when none is kept, else why not read, such as
	 *               {@link #NOT_CONNECTED}.
	 * @param holder Change it is the release of, when {@link #FETCHED}.
	 * @param commit Its commit, when {@link #FETCHED}.
	 */
	private record Lock(String status, String holder, String commit) {

		/**
		 * Whether none is kept.
		 */
		boolean isFree() {
			return NOT_FOUND.equals(this.status) || NOT_SET_UP.equals(this.status);
		}

		/**
		 * Whether it is the release of the change.
		 */
		boolean isMine(String id) {
			return FETCHED.equals(this.status) && id.equals(this.holder);
		}

		/**
		 * Whether what is kept is known, so is never taken as free, or as this
		 * change's, when not.
		 */
		boolean isKnown() {
			return this.isFree() || FETCHED.equals(this.status);
		}
	}

	/**
	 * Reads what is kept of the release branch in AWS, into
	 * {@link #KEPT_RELEASE}.
	 */
	private Lock readLock(Path folder, Git git) {
		String fetched = this.live.fetch(folder, Change.RELEASE_BRANCH);
		if (!FETCHED.equals(fetched)) {
			return new Lock(fetched, null, null);
		}
		try {
			return new Lock(FETCHED, holder(git, KEPT_RELEASE), git.commit(KEPT_RELEASE));
		} catch (Git.GitException ex) {
			return new Lock(FAILED, null, null);
		}
	}

	/**
	 * Obtains the change whose release a release branch is.
	 *
	 * @param git    {@link Git}.
	 * @param branch Release branch, or where it was fetched to.
	 * @return Identifier of the change, or <code>null</code>.
	 */
	private static String holder(Git git, String branch) {
		try {
			List<String> ids = git.trailers(Change.RELEASE_CHANGE, branch);
			return ids.isEmpty() ? null : ids.get(0).strip();
		} catch (Git.GitException ex) {
			return null;
		}
	}

	/**
	 * <p>
	 * Takes the release branch for the change, as its release starts: made
	 * here from where the change left {@link Git#MAIN}, with only the commit
	 * naming the change, then, where the code is kept in AWS, replacing what is
	 * kept of it, so another change's release sees it is held.
	 * <p>
	 * Anything that stops it being kept is left to the next push of the
	 * release, which checks again.
	 */
	private String lock(Path folder, Git git, String id) throws Git.GitException {
		String base = git.mergeBase(Git.MAIN, Change.BRANCH + id);
		git.makeBranch(Change.RELEASE_BRANCH, base, lockMessage(id), this.author(Person.OFFICEASSISTANT));
		if ((pipeline(git) != null) && this.live.isConnected()) {
			this.doing(KEEPING_CODE);
			// Made only when none is kept, or taken only while as the person was shown
			Held taking = this.held;
			Live.Answer kept = this.live.lease(folder, Change.RELEASE_BRANCH,
					(taking != null) ? taking.commit() : null);
			if (PUSH_REJECTED.equals(kept.status())) {
				kept = this.rejected(folder, git, id);
			}
			if (RELEASE_TAKEN.equals(kept.status())) {
				return RELEASE_TAKEN;
			} else if (!PUSHED.equals(kept.status())) {
				System.err.println("The release branch was not kept, so is kept with the next stage: "
						+ kept.status());
			}
		}
		return null;
	}

	/**
	 * Pushes the release branch again, once refused, only while it is this
	 * change's, as an earlier try of it left it, or none is kept.
	 *
	 * @return {@link Live.Answer}, {@link #RELEASE_TAKEN} when another change's
	 *         release holds it.
	 */
	private Live.Answer rejected(Path folder, Git git, String id) {
		Lock lock = this.readLock(folder, git);
		if (lock.isMine(id)) {
			return this.live.lease(folder, Change.RELEASE_BRANCH, lock.commit());
		} else if (lock.isFree()) {
			return this.live.lease(folder, Change.RELEASE_BRANCH, null);
		} else if (lock.isKnown()) {
			return new Live.Answer(RELEASE_TAKEN, null);
		}
		// Not known, so never replaced
		return new Live.Answer(lock.status(), null);
	}

	/**
	 * Pushes the release branch, adding to what is kept of it, else as
	 * {@link #rejected(Path, Git, String)}.
	 *
	 * @return {@link Live.Answer}, {@link #RELEASE_TAKEN} when another change's
	 *         release holds it.
	 */
	private Live.Answer keepLock(Path folder, Git git, String id) {
		Live.Answer kept = this.live.push(folder, Change.RELEASE_BRANCH);
		return PUSH_REJECTED.equals(kept.status()) ? this.rejected(folder, git, id) : kept;
	}

	/**
	 * Obtains the file naming the change whose release branch this computer has
	 * still to let go, as it could not, such as while not connected. It is kept
	 * in the project's Git folder, as going back clears {@link #WORK_FOLDER}.
	 *
	 * @param folder Folder of the project.
	 * @return File.
	 */
	static Path letGoFile(Path folder) {
		return folder.resolve(".git").resolve("officeassistant-let-go.json");
	}

	/**
	 * Lets go of the release branch kept in AWS, only while it is this
	 * change's, so a lock another computer took is never deleted. When
	 * keeping main, main is kept in AWS first, as it moves only under the lock.
	 * Not able to, it is let go once it can be, as noted in
	 * {@link #letGoFile(Path)}.
	 *
	 * @param isMainKept Whether {@link Git#MAIN} is kept in AWS first, as what
	 *                   went live, or the migrations a deploy applied.
	 */
	private void letGo(Path folder, Git git, String id, boolean isMainKept) throws IOException {
		Path left = letGoFile(folder);
		Lock lock = this.live.isConnected() ? this.readLock(folder, git) : new Lock(NOT_CONNECTED, null, null);
		if (lock.isKnown() && !lock.isMine(id)) {
			// None, or another's, so nothing to let go
			Files.deleteIfExists(left);
			return;
		}
		String done = lock.status();
		if (lock.isMine(id)) {
			Live.Answer kept = isMainKept ? this.live.push(folder, Git.MAIN) : new Live.Answer(PUSHED, null);
			if (PUSH_REJECTED.equals(kept.status())) {
				// Moved on in AWS though this held the lock, so never kept from here
				System.err.println("main could not be kept, as it moved on in AWS");
			}
			done = (PUSHED.equals(kept.status()) || PUSH_REJECTED.equals(kept.status()))
					? this.live.deleteBranch(folder, Change.RELEASE_BRANCH, lock.commit())
					: kept.status();
			if (DELETED.equals(done) || PUSH_REJECTED.equals(done)) {
				// Let go, or taken meanwhile by another
				Files.deleteIfExists(left);
				return;
			}
		}
		// Not able to, so let go once able, with main kept first
		System.err.println("The release branch is let go once it can be: " + done);
		Files.writeString(left, mapper.writeValueAsString(Map.of("id", id, "main", isMainKept)) + "\n",
				StandardCharsets.UTF_8);
	}

	/**
	 * Lets go of a release branch this computer could not let go before, once
	 * connected.
	 */
	void letGoLeft(Path folder, Git git) {
		Path left = letGoFile(folder);
		JsonNode noted = read(left);
		if ((noted == null) || !this.live.isConnected()) {
			return;
		}
		try {
			this.letGo(folder, git, noted.path("id").asString(), noted.path("main").asBoolean(false));
		} catch (IOException ex) {
			System.err.println("The release branch could not be let go: " + ex.getMessage());
		}
	}

	/**
	 * Message of the commit starting the release branch, naming its change.
	 */
	private static String lockMessage(String id) {
		return "Release the change " + id + "\n\n" + Change.RELEASE_CHANGE + ": " + id;
	}

	/**
	 * Keeps the release branch, with the stage just committed, where the code
	 * is kept in AWS, so the release carries on from it.
	 *
	 * @return <code>null</code>, or {@link #RELEASE_TAKEN} when another
	 *         change's release took it.
	 */
	private String keepRelease(Path folder, Git git, String id) {
		if ((pipeline(git) == null) || !this.live.isConnected()) {
			return null;
		}
		Live.Answer kept = this.keepLock(folder, git, id);
		if (RELEASE_TAKEN.equals(kept.status())) {
			return RELEASE_TAKEN;
		} else if (!PUSHED.equals(kept.status())) {
			System.err.println("The release branch was not kept, so is kept with the next stage: " + kept.status());
		}
		return null;
	}


	/**
	 * Takes a newer {@link Git#MAIN} into the change as its release starts, as
	 * {@link #takeKeptMain(Path)}, merged in under OfficeAssistant, so no commit
	 * of the person's is rewritten, and the release is made from it.
	 *
	 * @return <code>null</code> once taken in, or nothing to take in,
	 *         {@link #JOINING_MAIN} when it conflicts with the change, left open
	 *         for the AI to join, else {@link #MAIN_CONFLICT}.
	 */
	private String takeKeptMainInto(Path folder, Git git, String id) throws Git.GitException {
		if (MAIN_CONFLICT.equals(this.takeKeptMain(folder))) {
			return MAIN_CONFLICT;
		}
		String changeBranch = Change.BRANCH + id;
		if (git.holds(Git.MAIN, changeBranch)) {
			return null;
		}
		if (!changeBranch.equals(git.branch())) {
			git.switchTo(changeBranch);
		}
		try {
			if (!git.mergeLeavingConflicts(Git.MAIN, "Take in main, which moved on while the change " + id
					+ " was made", this.author(Person.OFFICEASSISTANT))) {
				// Left open, so the AI joins them in prototyping, and the person tries it
				return JOINING_MAIN;
			}
		} catch (Git.GitException ex) {
			return MAIN_CONFLICT;
		}
		return null;
	}

	/**
	 * Pauses for the person to connect to AWS again, when the session ended
	 * and a try is left.
	 */
	private boolean isPausedToConnect(Path folder, int attempt, String status) throws IOException {
		if (NOT_CONNECTED.equals(status) && (attempt < TRIES)
				&& this.pause(folder, new Paused(Stage.GOING_LIVE, attempt + 1, status, NOT_CONNECTED))) {
			this.live.connect();
			return true;
		}
		return false;
	}

	/**
	 * Obtains what going live waits for the person to do first.
	 *
	 * @return {@link #NOT_CONNECTED}, {@link #NO_REGION}, or <code>null</code>
	 *         when nothing.
	 */
	private String needs(Git git) throws Git.GitException {
		if (!this.live.isConnected()) {
			return NOT_CONNECTED;
		}
		return this.live.isRegionChosen(git) ? null : NO_REGION;
	}

	/**
	 * Indicates whether the Region is chosen: an earlier change went live, or
	 * the person chose it in this release.
	 *
	 * @param git {@link Git} of the project.
	 * @return <code>true</code> if chosen.
	 * @throws Git.GitException If Git fails.
	 */
	static boolean isRegionChosen(Git git) throws Git.GitException {
		return git.trailers(TRAILER, Git.MAIN).contains(Stage.GOING_LIVE.id())
				|| git.trailers(TRAILER, Git.MAIN + "..HEAD").contains(REGION);
	}

	/**
	 * Where the application is live, and whether its first administrator is
	 * still to be added.
	 *
	 * @param address               Address, or <code>null</code> when not known.
	 * @param isAdministratorNeeded Whether the first administrator is still to
	 *                              be added.
	 */
	public record Deployed(String address, boolean isAdministratorNeeded) {
	}

	/**
	 * Commits what is live onto the branch the project is on,
	 * {@link Git#MAIN}, when it is new or has changed, so it goes wherever the
	 * code goes: where the application is live, and the migrations applied to
	 * its database that is live.
	 *
	 * @param git     {@link Git} of the project.
	 * @param address Address, or <code>null</code> when not known, so kept as
	 *                it was.
	 * @param applied Migrations applied, or <code>null</code> when not known,
	 *                so kept as they were.
	 * @param author  {@link Git.Author}.
	 */
	static void commitLive(Git git, String address, List<Map<String, Object>> applied, Git.Author author)
			throws IOException, Git.GitException {
		Path file = git.folder().resolve(LIVE_FILE);
		String was = Files.isRegularFile(file) ? Files.readString(file) : null;
		String content = liveContent(was, address, applied);
		if ((content == null) || content.equals(was)) {
			return;
		}
		Files.writeString(file, content, StandardCharsets.UTF_8);
		boolean isMoved = (address != null) && !address.isBlank() && !address.equals(readAddress(was));
		git.commitFile(LIVE_FILE, isMoved ? "Live at " + address
				: "The database that is live is at " + level(readApplied(content)), author);
	}

	/**
	 * Obtains what {@link #LIVE_FILE} holds once what is known is put in it.
	 *
	 * @param was     What it held, or <code>null</code>.
	 * @param address Address, or <code>null</code> to keep it as it was.
	 * @param applied Migrations applied, or <code>null</code> to keep them as
	 *                they were.
	 * @return Content, or <code>was</code> when nothing is known to keep.
	 */
	static String liveContent(String was, String address, List<Map<String, Object>> applied) {
		String keptAddress = ((address != null) && !address.isBlank()) ? address : readAddress(was);
		List<Map<String, Object>> wasApplied = readApplied(was);
		List<Map<String, Object>> keptApplied = (applied != null) ? applied : wasApplied;
		if ((keptApplied != null) && keptApplied.isEmpty() && ((wasApplied == null) || wasApplied.isEmpty())) {
			keptApplied = null; // no database, so nothing to say of it
		}
		if ((keptAddress == null) && (keptApplied == null)) {
			return was;
		}
		Map<String, Object> live = new LinkedHashMap<>();
		live.put("version", 1);
		if (keptAddress != null) {
			live.put("address", keptAddress);
		}
		if (keptApplied != null) {
			List<Map<String, Object>> migrations = new ArrayList<>();
			for (Map<String, Object> each : keptApplied) {
				Map<String, Object> migration = new LinkedHashMap<>();
				for (String key : List.of("version", "script", "checksum")) {
					if (each.get(key) != null) {
						migration.put(key, each.get(key));
					}
				}
				migrations.add(migration);
			}
			live.put("applied", migrations);
		}
		return mapper.writeValueAsString(live) + "\n";
	}

	/**
	 * Reads the migrations applied from the content of {@link #LIVE_FILE}.
	 *
	 * @return Migrations applied, or <code>null</code> when it names none.
	 */
	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> readApplied(String content) {
		if ((content == null) || content.isBlank()) {
			return null;
		}
		try {
			JsonNode applied = mapper.readTree(content).path("applied");
			return applied.isArray() ? mapper.convertValue(applied, List.class) : null;
		} catch (RuntimeException ex) {
			return null;
		}
	}

	/**
	 * Reads the address from the content of {@link #LIVE_FILE}.
	 */
	private static String readAddress(String content) {
		if ((content == null) || content.isBlank()) {
			return null;
		}
		try {
			String address = mapper.readTree(content).path("address").asString(null);
			return ((address == null) || address.isBlank()) ? null : address;
		} catch (RuntimeException ex) {
			return null;
		}
	}

	/**
	 * Keeps whether the live application's first administrator is still to be
	 * added.
	 */
	private static void administratorNeeded(Path folder, boolean isNeeded) {
		administratorNeeded(folder, isNeeded, keptWays(folder.resolve(WORK_FOLDER).resolve(ADMINISTRATOR_FILE)));
	}

	/**
	 * Determines whether to find again if the live application needs its first
	 * administrator: the first time, while one is needed, and whenever its ways
	 * of signing in changed since, as an administrator may then no longer sign
	 * in. Ways not read change nothing.
	 *
	 * @param administrator File kept of whether one is needed.
	 * @param known         {@link Deployed} as kept, or <code>null</code>.
	 * @param ways          Id of each way of making an administrator now, or
	 *                      <code>null</code> when not read.
	 * @return Whether to find again.
	 */
	static boolean isAdministratorAsked(Path administrator, Deployed known, List<String> ways) {
		if (!Files.isRegularFile(administrator) || ((known != null) && known.isAdministratorNeeded())) {
			return true;
		}
		return (ways != null) && !ways.equals(keptWays(administrator));
	}

	/**
	 * Obtains the ways of signing in kept with whether an administrator is
	 * needed.
	 *
	 * @return Id of each way, or <code>null</code> when none were kept.
	 */
	private static List<String> keptWays(Path administrator) {
		try {
			if (!Files.isRegularFile(administrator)) {
				return null;
			}
			JsonNode ways = mapper.readTree(Files.readString(administrator)).path("ways");
			if (!ways.isArray()) {
				return null;
			}
			List<String> ids = new ArrayList<>();
			ways.forEach((way) -> ids.add(way.asString("")));
			return ids;
		} catch (IOException | RuntimeException ex) {
			return null;
		}
	}

	/**
	 * Obtains the id of each way the live application has of making an
	 * administrator.
	 *
	 * @return Ids, or <code>null</code> when they could not be read.
	 */
	private List<String> wayIds(Path folder) {
		Live.Ways ways = this.live.administratorWays(folder);
		return READ.equals(ways.status()) ? ways.ways().stream().map(Live.AdministratorWay::id).sorted().toList()
				: null;
	}

	/**
	 * Keeps whether the live application's first administrator is still to be
	 * added, with the ways of signing in it was found for.
	 *
	 * @param ways Id of each way of making an administrator, or
	 *             <code>null</code> when not known.
	 */
	private static void administratorNeeded(Path folder, boolean isNeeded, List<String> ways) {
		try {
			Path work = folder.resolve(WORK_FOLDER);
			Files.createDirectories(work);
			Map<String, Object> administrator = new LinkedHashMap<>();
			administrator.put("version", 1);
			administrator.put("needed", isNeeded);
			if (ways != null) {
				administrator.put("ways", ways);
			}
			Files.writeString(work.resolve(ADMINISTRATOR_FILE), mapper.writeValueAsString(administrator),
					StandardCharsets.UTF_8);
		} catch (IOException ex) {
			System.err.println("Whether the first administrator is needed could not be kept: " + ex.getMessage());
		}
	}

	/**
	 * Obtains where the application is live.
	 *
	 * @param folder Folder of the project.
	 * @return {@link Deployed}, or <code>null</code> when not known.
	 */
	public static Deployed deployed(Path folder) {
		try {
			// As committed, here or else on main, so known on any computer
			Path file = folder.resolve(LIVE_FILE);
			String address = readAddress(Files.isRegularFile(file) ? Files.readString(file) : null);
			if (address == null) {
				address = readAddress(new Git(folder).read(Git.MAIN, LIVE_FILE));
			}
			// Deployed on this computer, even with no address, as on AWS Emulator
			Path administrator = folder.resolve(WORK_FOLDER).resolve(ADMINISTRATOR_FILE);
			boolean isDeployedHere = Files.isRegularFile(administrator);
			if ((address == null) && !isDeployedHere) {
				return null;
			}
			boolean isNeeded = isDeployedHere
					&& mapper.readTree(Files.readString(administrator)).path("needed").asBoolean(false);
			return new Deployed(address, isNeeded);
		} catch (IOException | RuntimeException ex) {
			return null;
		}
	}

	/**
	 * Obtains where the application is live.
	 *
	 * @param folder Folder of the project.
	 * @return Address, or <code>null</code> when not known.
	 */
	public static String liveAddress(Path folder) {
		Deployed deployed = deployed(folder);
		return (deployed == null) ? null : deployed.address();
	}

	/**
	 * Obtains the ways the live application has of making an administrator,
	 * for the first, and any other at any time.
	 *
	 * @param folder Folder of the project.
	 * @return {@link Live.Ways}, {@link #NOT_DEPLOYED} as its status when not
	 *         live.
	 */
	public Live.Ways administratorWays(Path folder) {
		if (deployed(folder) == null) {
			return new Live.Ways(NOT_DEPLOYED, List.of());
		}
		return this.live.administratorWays(folder);
	}

	/**
	 * Gives the person the web window at a way's sign in, so they sign in to
	 * the live application as they will as its administrator.
	 *
	 * @param folder Folder of the project.
	 * @param way    Id of the way.
	 * @return {@link #OPENED}, {@link #NO_SUCH_WAY}, or the status of reading
	 *         the ways.
	 */
	public String openSignIn(Path folder, String way) {
		Live.Ways ways = this.administratorWays(folder);
		if (!READ.equals(ways.status())) {
			return ways.status();
		}
		Live.AdministratorWay found = find(ways, way);
		if ((found == null) || (found.signInAddress() == null)) {
			return NO_SUCH_WAY;
		}
		this.live.openSignIn(found.signInAddress());
		return OPENED;
	}

	/**
	 * Makes an administrator of the live application by one of its ways: from
	 * what the person typed into OfficeAssistant's page, or from who signed in
	 * in the web window, read by its cookies. Neither is written down, nor seen
	 * by the AI. Any number may be made, the first while going live, and others
	 * at any time.
	 *
	 * @param folder  Folder of the project.
	 * @param way     Id of the way.
	 * @param answers Answers to its fields, by name.
	 * @return {@link Live.Added}.
	 */
	public Live.Added addAdministrator(Path folder, String way, Map<String, String> answers) {
		Live.Ways ways = this.administratorWays(folder);
		if (!READ.equals(ways.status())) {
			return new Live.Added(ways.status(), null);
		}
		Live.AdministratorWay found = find(ways, way);
		if (found == null) {
			return new Live.Added(NO_SUCH_WAY, null);
		}
		String cookies = null;
		if (found.signInAddress() != null) {
			cookies = this.live.readCookies(found.signInAddress());
			if ((cookies == null) || cookies.isBlank()) {
				return new Live.Added(NOT_SIGNED_IN, null);
			}
		}
		Live.Added added = this.live.addAdministrator(folder, way, (answers == null) ? Map.of() : answers,
				cookies);
		if (ADDED.equals(added.status())
				&& Files.isRegularFile(folder.resolve(WORK_FOLDER).resolve(ADMINISTRATOR_FILE))) {
			administratorNeeded(folder, false);
		}
		return added;
	}

	private static Live.AdministratorWay find(Live.Ways ways, String id) {
		return ways.ways().stream().filter((each) -> each.id().equals(id)).findFirst().orElse(null);
	}

	/**
	 * Chooses the Region the application runs in, as the person confirms while
	 * going live waits for it. Written to the application's
	 * <code>&lt;region&gt;</code> and committed on the release branch.
	 *
	 * @param folder Folder of the project.
	 * @param region Region, such as <code>ap-southeast-2</code>.
	 * @return {@link Status#STARTED} once chosen, so going live carries on when
	 *         connected, else why not.
	 */
	public Status chooseRegion(Path folder, String region) {
		synchronized (this) {
			if (this.running) {
				return Status.ALREADY_RELEASING;
			}
			Git git = new Git(folder);
			try {
				Reached reached = git.isRepository() ? reached(git) : null;
				if ((reached == null) || (reached.stage() != Stage.GOING_LIVE)) {
					return Status.NOT_RELEASING;
				}
				net.officefloor.build.mcp.Project.find(folder).setRegion(region);
				git.commitAll("Run the application in " + region + "\n\n" + TRAILER + ": " + REGION,
						this.author(Person.OFFICEASSISTANT));
			} catch (IllegalArgumentException ex) {
				return Status.FAILED;
			} catch (Git.GitException | IOException | RuntimeException ex) {
				System.err.println("The Region could not be chosen: " + ex.getMessage());
				return Status.FAILED;
			}
		}
		return Status.STARTED;
	}

	/**
	 * Paths left out of counting a change: what is never deployed, and lock
	 * files.
	 */
	private static String[] notCounted() {
		List<String> excluded = new ArrayList<>(List.of(Change.CHANGES, TESTS, SEED, WORK_FOLDER, LIVE_FILE));
		excluded.addAll(List.of(LOCK_FILES));
		return excluded.toArray(String[]::new);
	}

	/**
	 * Obtains the release candidate: the commit making the change again
	 * cleanly.
	 */
	private static String candidate(Git git) throws Git.GitException {
		return git.commitWith(TRAILER, Set.of(Stage.CLEAN_CODE.id()), false, Git.MAIN + "..HEAD");
	}

	/**
	 * Obtains the commit last checked: the release candidate, or the last
	 * fixes of final review that passed.
	 */
	private static String lastChecked(Git git) throws Git.GitException {
		return git.commitWith(TRAILER, Set.of(Stage.CLEAN_CODE.id(), Stage.REVIEW.id()), true,
				Git.MAIN + "..HEAD");
	}

	/**
	 * Counts the lines final review's fixes change in all, from the release
	 * candidate, counting what is not yet committed, as the size warning counts.
	 */
	private long fixLines(Git git) throws Git.GitException {
		String candidate = candidate(git);
		return (candidate == null) ? 0 : git.linesChanged(candidate, notCounted());
	}

	/**
	 * Determines whether a fix is committed but not yet checked, as when
	 * OfficeAssistant stopped while checking it. Only what is committed counts,
	 * as the AI may be making a fix.
	 */
	private static boolean isUnreviewed(Git git) throws Git.GitException {
		String checked = lastChecked(git);
		if (checked == null) {
			return false;
		}
		return git.changedBetween(checked, "HEAD").stream()
				.anyMatch((path) -> !path.startsWith(Change.CHANGES + "/"));
	}

	/**
	 * Determines whether a fix is being made: code changed but not committed.
	 * What the person did while trying it is in {@link Change#CHANGES}.
	 */
	private static boolean isFixing(Git git) throws Git.GitException {
		return git.changed("HEAD", ".", true).stream().anyMatch((path) -> !path.startsWith(Change.CHANGES + "/"));
	}

	/**
	 * <p>
	 * Goes back to prototyping from final review: the release candidate and the
	 * fixes made to it become the prototype's starting point, committed on the
	 * change's branch, so nothing is lost. The release branch is removed.
	 * <p>
	 * The change's guidance in <code>AGENTS.md</code> is prototyping's again.
	 */
	private void takeBack(Git git, Path folder, String id) throws Git.GitException, IOException {
		String changeBranch = Change.BRANCH + id;
		String releaseBranch = Change.RELEASE_BRANCH;
		if (releaseBranch.equals(git.branch())) {
			if (!git.isClean()) {
				git.commitAll("Keep what was fixed of the change " + id + " in final review",
						this.author(Person.OFFICEASSISTANT));
			}
			git.switchTo(changeBranch);
		}
		if (git.hasBranch(releaseBranch)) {
			String prototype = git.commit("HEAD");
			git.takeAllFrom(releaseBranch);
			git.takeFrom(prototype, Change.AGENTS_FILE);
			git.commitAll("Take the release candidate of the change " + id + " back to prototyping",
					this.author(Person.OFFICEASSISTANT));
			git.deleteBranch(releaseBranch);
		}
		Path work = folder.resolve(WORK_FOLDER);
		if (Files.isDirectory(work)) {
			try (Stream<Path> paths = Files.walk(work)) {
				for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(path);
				}
			}
		}
	}

	/**
	 * What came of trying a stage.
	 *
	 * @param passed Whether it passed.
	 * @param paused Whether the run paused, for the person to carry on.
	 * @param status Status the last try failed with, or <code>null</code>.
	 */
	private record Tried(boolean passed, boolean paused, String status) {
	}

	/**
	 * Tries a stage, up to {@link #TRIES} times in all, committing it once it
	 * passes. Final review's first try is the person's own fix, so it is checked
	 * without asking the AI, and its commit waits for the whole review to pass.
	 *
	 * @param from    Try to start from.
	 * @param failed  Status the try before failed with, or <code>null</code>.
	 * @param carryOn Whether the first try carries on from where it paused.
	 */
	private Tried tryStage(Path folder, Git git, String project, String id, Stage stage, int from, String failed,
			boolean carryOn) throws Git.GitException, IOException, InterruptedException {
		String status = failed;
		for (int attempt = from; attempt <= TRIES; attempt++) {
			boolean carrying = carryOn && (attempt == from);
			if (this.isCancelled()) {
				break;
			}
			this.progress(stage, attempt, status);
			if (stage == Stage.CLEAN_CODE) {
				this.prepareCleanCode(git, folder, id, (attempt == 1) && !carrying);
			}
			if ((stage == Stage.SECURITY) && (attempt == 1) && !carrying) {
				// Only the attack of this stage proves it made
				Files.deleteIfExists(folder.resolve(WORK_FOLDER).resolve(REQUESTS_FILE));
			}
			if (stage == Stage.SECURITY) {
				// Running, so it is attacked as it would be live
				this.doing(STARTING);
				this.run(folder);
				this.doing(null);
				if (this.isCancelled()) {
					break;
				}
			}
			if ((stage != Stage.REVIEW) || (attempt > 1) || carrying) {
				Turn turn = this.turn(project, stage, id, status, attempt, carrying);
				if (this.isCancelled()) {
					break;
				}
				if (turn.reason() != null) {
					if (PAUSING.contains(turn.reason())) {
						// Not the change's, so kept for the person to carry on
						if (this.pause(folder, new Paused(stage, attempt, status, turn.reason()))) {
							return new Tried(false, true, status);
						}
						break;
					}
					status = turn.reason();
					continue;
				}
			}
			this.doing(CHECKING);
			status = this.judge(stage, git, folder, id);
			if (isFault(stage, status)) {
				return this.faulted(folder, project, id, stage, attempt, status);
			}
			if ((stage == Stage.SECURITY) && NOT_FIXED.equals(status) && !this.followUp.isEmpty()) {
				// One follow up, naming only what must be fixed, never looking again
				Turn followed = this.followUpTurn(project, id, attempt);
				if (this.isCancelled()) {
					break;
				}
				if (followed.reason() != null) {
					if (PAUSING.contains(followed.reason())) {
						if (this.pause(folder, new Paused(stage, attempt, status, followed.reason()))) {
							return new Tried(false, true, status);
						}
						break;
					}
					status = followed.reason();
					continue;
				}
				this.doing(CHECKING);
				status = this.judge(stage, git, folder, id);
				if (isFault(stage, status)) {
					return this.faulted(folder, project, id, stage, attempt, status);
				}
			}
			if ((stage == Stage.REVIEW) && KEPT_STATUSES.contains(status)) {
				// A fix changing what is kept is got right while prototyping
				break;
			}
			if (PASSED.equals(status)) {
				if (stage != Stage.REVIEW) {
					git.commitAll(commitMessage(stage, id) + "\n\n" + TRAILER + ": " + stage.id(),
							this.author(this.provider.get()));
					if (RELEASE_TAKEN.equals(this.keepRelease(folder, git, id))) {
						return new Tried(false, false, RELEASE_TAKEN);
					}
				}
				return new Tried(true, false, status);
			}
		}
		return new Tried(false, false, status);
	}

	/**
	 * Message of the commit of a stage.
	 */
	private static String commitMessage(Stage stage, String id) {
		switch (stage) {
		case TESTS:
			return "Write the tests of the change " + id;
		case CLEAN_CODE:
			return "Make the change " + id + " again cleanly";
		case REVIEW:
			return "Check the fixes of the change " + id + " in final review";
		default:
			return "Fix what the security check of the change " + id + " found";
		}
	}

	/**
	 * <p>
	 * Makes the release branch ready for the clean code stage: started from
	 * where the change left {@link Git#MAIN}, with <code>tests</code>,
	 * <code>seed</code> and the change's folder as the tests stage left them,
	 * and the prototype's whole change written as one diff, which Git ignores.
	 * <p>
	 * The lock files the prototype changed are taken as they are, and left out
	 * of the diff. The tools wrote them, and the AI remaking the change can drop
	 * a line of one, such as a package's integrity, which the deploy then can
	 * not find.
	 * <p>
	 * A later try only puts back the tests, so the AI's work is kept.
	 */
	private void prepareCleanCode(Git git, Path folder, String id, boolean first)
			throws Git.GitException, IOException {
		String changeBranch = Change.BRANCH + id;
		String releaseBranch = Change.RELEASE_BRANCH;
		if (!first && releaseBranch.equals(git.branch())) {
			git.takeFrom(changeBranch, TESTS);
			return;
		}
		String base = git.mergeBase(Git.MAIN, changeBranch);
		Path work = folder.resolve(WORK_FOLDER);
		Files.createDirectories(work);
		List<String> excluded = new ArrayList<>(List.of(Change.CHANGES, TESTS, SEED));
		excluded.addAll(List.of(LOCK_FILES));
		git.diff(work.resolve(DIFF_FILE), base, changeBranch, excluded.toArray(String[]::new));
		if (!releaseBranch.equals(git.branch())) {
			if (!git.hasBranch(releaseBranch) || !id.equals(holder(git, releaseBranch))
					|| !base.equals(git.commit(releaseBranch + "~1"))) {
				// Taken as the release started, else left by a run that stopped part way
				git.makeBranch(releaseBranch, base, lockMessage(id), this.author(Person.OFFICEASSISTANT));
			}
			git.switchTo(releaseBranch);
		}
		git.takeFrom(changeBranch, TESTS, SEED, Change.CHANGES + "/" + id);
		String[] locks = git.changedBetween(base, changeBranch).stream()
				.filter((path) -> LOCK_FILE_NAMES.contains(path.substring(path.lastIndexOf('/') + 1)))
				.toArray(String[]::new);
		if (locks.length > 0) {
			git.takeFrom(changeBranch, locks);
		}
		Change.writeSection(folder, Change.releasingSection(id));
	}

	/**
	 * Judges a stage, from Git, the files it knows, and <code>check</code>.
	 *
	 * @return Fixed status.
	 */
	private String judge(Stage stage, Git git, Path folder, String id) throws Git.GitException {
		Path changeFolder = folder.resolve(Change.CHANGES).resolve(id);
		switch (stage) {
		case TESTS:
			String base = git.mergeBase(Git.MAIN, "HEAD");
			if (git.changed(base, TESTS, true).isEmpty()) {
				// Only a change to how it looks, or its configuration, needs none
				return isNoTests(read(changeFolder.resolve(TESTS_FILE))) ? this.checked(git, false, null, null) : NO_TESTS;
			}
			// The prototype's code is made clean in the next stage, so its quality is checked there
			String checked = this.checked(git, false, null, null);
			if (!PASSED.equals(checked)) {
				return checked;
			}
			// At least one test must fail without the change, or none tests it
			String before = this.checker.checkBefore(base);
			if (CHECKED.equals(before)) {
				return NOT_TESTING_CHANGE;
			} else if (!CHECK_FAILED.equals(before)) {
				// Released tests must run, so try writing them again
				return NOT_CHECKED;
			}
			return PASSED;
		case CLEAN_CODE:
			if (!git.changed(Change.BRANCH + id, TESTS, true).isEmpty()) {
				return TESTS_CHANGED;
			}
			String kept = this.kept(git, folder);
			if (kept != null) {
				return kept;
			}
			if (!isSummary(read(changeFolder.resolve(RELEASE_FILE)))) {
				return NO_SUMMARY;
			}
			break;
		case SECURITY:
			return this.judgeSecurity(git, folder, changeFolder);
		case REVIEW:
			// A fix may change what is kept, after clean code checked it
			String fixKept = this.kept(git, folder);
			if (fixKept != null) {
				return fixKept;
			}
			// Every test, with the quality, as the security stage comes after
			return this.checked(git, true, git.mergeBase(Git.MAIN, "HEAD"), changeFolder);
		default:
			throw new IllegalArgumentException("Nothing to judge for " + stage);
		}
		// The code to release, so how much of the change its tests run is measured
		return this.checked(git, true, git.mergeBase(Git.MAIN, "HEAD"), changeFolder);
	}

	/**
	 * Checks the change keeps what the application that is live already keeps:
	 * the key value store's shape, and the migrations against what is live,
	 * with the schema's path. Clean code checks it first, and the security
	 * stage and final review again, as each may change the code after.
	 *
	 * @param git    {@link Git}.
	 * @param folder Project's folder.
	 * @return <code>null</code> when kept, else one of {@link #KEPT_STATUSES}.
	 * @throws Git.GitException If fails.
	 */
	private String kept(Git git, Path folder) throws Git.GitException {
		if (!isStoreShapeKept(git, folder)) {
			return STORE_SHAPE_CHANGED;
		}
		return this.schema(git, folder);
	}

	/**
	 * Determines whether the key value store's seed data keeps every field and
	 * key of each table on {@link Git#MAIN}, as only what went live is there.
	 *
	 * @param git    {@link Git}.
	 * @param folder Project's folder.
	 * @return <code>true</code> when kept, or when nothing is kept on
	 *         {@link Git#MAIN}.
	 * @throws Git.GitException If fails.
	 */
	static boolean isStoreShapeKept(Git git, Path folder) throws Git.GitException {
		if (!git.has(Git.MAIN, SEED_STORE)) {
			return true;
		}
		for (String table : git.files(Git.MAIN, SEED_STORE)) {
			if (!table.endsWith(".json")) {
				continue;
			}
			JsonNode released;
			try {
				released = mapper.readTree(git.read(Git.MAIN, SEED_STORE + "/" + table));
			} catch (RuntimeException ex) {
				continue; // Not valid as released, so no shape to keep
			}
			Path changed = folder.resolve(SEED_STORE).resolve(table);
			if (!isShapeKept(released, Files.isRegularFile(changed) ? read(changed) : null)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Determines whether a table's seed data keeps the shape released: each key
	 * with each of its fields. Keys and fields may be added.
	 *
	 * @param released Table's seed data as released.
	 * @param changed  Table's seed data in the change, or <code>null</code> if
	 *                 it has none, or none that is valid.
	 * @return <code>true</code> when kept.
	 */
	static boolean isShapeKept(JsonNode released, JsonNode changed) {
		if ((released == null) || !released.isObject()) {
			return true;
		}
		if ((changed == null) || !changed.isObject()) {
			return released.isEmpty();
		}
		for (Map.Entry<String, JsonNode> entry : released.properties()) {
			JsonNode kept = changed.get(entry.getKey());
			if ((kept == null) || !kept.isObject()) {
				return false;
			}
			for (String field : entry.getValue().propertyNames()) {
				if (!kept.has(field)) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * <p>
	 * Checks the change's migrations can be applied while the code that is live
	 * keeps running, as the deploy migrates before the new code answers.
	 * <p>
	 * What is live is read from AWS itself, as the release started, or now
	 * should it not have been read, never from {@link #LIVE_FILE}. The start is
	 * the application's version: the commit that last went live, on
	 * {@link Git#MAIN}. Every migration on {@link Git#MAIN} went live or was
	 * applied by a release that failed after migrating, so must be kept as it
	 * is. OfficeBuild then checks the path from the start, through what is
	 * applied, to each new migration.
	 * <p>
	 * Nothing is checked while the application has no database that is live.
	 *
	 * @param git    {@link Git}.
	 * @param folder Project's folder.
	 * @return <code>null</code> when the migrations can be applied, else one of
	 *         {@link #SCHEMA_STATUSES}.
	 * @throws Git.GitException If fails.
	 */
	String schema(Git git, Path folder) throws Git.GitException {
		this.schemaMessage = null;
		Path history = folder.resolve(WORK_FOLDER).resolve(HISTORY_FILE);
		String status = historyStatus(read(history));
		if ((status == null) || NOT_READ.equals(status)) {
			status = this.readHistory(git, folder);
		}
		if (NO_DATABASE.equals(status)) {
			return null; // nothing live, so nothing kept
		} else if (!DATABASE_LIVE.equals(status)) {
			this.schemaMessage = "The migrations applied to the database that is live could not be read from AWS.";
			return SCHEMA_NOT_CHECKED;
		}
		String live = git.commitWith(TRAILER, Set.of(Stage.GOING_LIVE.id()), true, Git.MAIN);
		if (live == null) {
			this.schemaMessage = "The database is live, but no code that went live is on main.";
			return SCHEMA_NOT_CHECKED;
		}

		// Those on main went live, or were applied, so are kept as they are
		Path migrations = folder.resolve(MIGRATIONS);
		if (git.has(Git.MAIN, MIGRATIONS)) {
			for (String file : git.files(Git.MAIN, MIGRATIONS)) {
				Path kept = migrations.resolve(file);
				if (!Files.isRegularFile(kept)) {
					this.schemaMessage = "Migration " + file + " is gone.";
					return MIGRATION_MISSING;
				}
				String applied = git.read(Git.MAIN, MIGRATIONS + "/" + file);
				try {
					if ((applied == null) || !applied.strip().equals(Files.readString(kept).strip())) {
						this.schemaMessage = "Migration " + file + " was changed.";
						return MIGRATION_CHANGED;
					}
				} catch (IOException ex) {
					this.schemaMessage = "Migration " + file + " could not be read.";
					return SCHEMA_NOT_CHECKED;
				}
			}
		}

		// The path from what is live, through what is applied, to the change
		Schema checked = this.checker.checkSchema(folder, live, history);
		if (CHECKED.equals(checked.status())) {
			return null;
		}
		this.schemaMessage = checked.message();
		return SCHEMA_STATUSES.contains(checked.status()) ? checked.status() : SCHEMA_NOT_CHECKED;
	}

	/**
	 * Indicates whether the application may have a database, its migrations
	 * being in the code that last went live, on {@link Git#MAIN}, in the
	 * project or on the release branch. With none, no database was ever made,
	 * as {@link Git#MAIN} holds every migration that went live or was applied.
	 */
	private static boolean isDatabase(Git git, Path folder) throws Git.GitException {
		String live = git.commitWith(TRAILER, Set.of(Stage.GOING_LIVE.id()), true, Git.MAIN);
		return Files.isDirectory(folder.resolve(MIGRATIONS)) || git.has(Git.MAIN, MIGRATIONS)
				|| ((live != null) && git.has(live, MIGRATIONS)) || git.has(Change.RELEASE_BRANCH, MIGRATIONS);
	}

	/**
	 * Obtains the status of what {@link #HISTORY_FILE} holds.
	 *
	 * @param history Content of {@link #HISTORY_FILE}, or <code>null</code>.
	 * @return {@link #DATABASE_LIVE}, {@link #NO_DATABASE}, {@link #NOT_READ},
	 *         or <code>null</code> when none is kept.
	 */
	static String historyStatus(JsonNode history) {
		if ((history == null) || !history.isObject()) {
			return null;
		}
		String status = history.path("status").asString(null);
		return (DATABASE_LIVE.equals(status) || NO_DATABASE.equals(status)) ? status : NOT_READ;
	}

	/**
	 * Obtains the migrations applied, as {@link #HISTORY_FILE} holds them.
	 */
	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> applied(JsonNode history) {
		if ((history == null) || !history.path("applied").isArray()) {
			return List.of();
		}
		return mapper.convertValue(history.path("applied"), List.class);
	}

	/**
	 * <p>
	 * Reads from AWS the migrations applied to the database that is live,
	 * keeping them in {@link #HISTORY_FILE}, so the change is checked against
	 * what AWS holds, never against {@link #LIVE_FILE}.
	 * <p>
	 * An application whose code never held a migration has no database, so
	 * nothing is asked of AWS.
	 *
	 * @return {@link #DATABASE_LIVE}, {@link #NO_DATABASE} or {@link #NOT_READ}.
	 */
	String readHistory(Git git, Path folder) {
		String status;
		List<Map<String, Object>> applied = List.of();
		boolean isDatabase;
		try {
			isDatabase = isDatabase(git, folder);
		} catch (Git.GitException ex) {
			isDatabase = true; // so asked of AWS
		}
		if (!isDatabase) {
			status = NO_DATABASE;
		} else {
			Live.History read = this.live.history(folder);
			if (READ.equals(read.status()) && (read.applied() != null) && !read.applied().isEmpty()) {
				status = DATABASE_LIVE;
				applied = read.applied();
			} else if (READ.equals(read.status()) || NOT_DEPLOYED.equals(read.status())) {
				status = NO_DATABASE;
			} else {
				System.err.println("The migrations applied could not be read: " + read.status());
				status = NOT_READ;
			}
		}
		Path history = folder.resolve(WORK_FOLDER).resolve(HISTORY_FILE);
		try {
			Map<String, Object> kept = new LinkedHashMap<>();
			kept.put("version", 1);
			kept.put("status", status);
			kept.put("applied", applied);
			Files.createDirectories(history.getParent());
			Files.writeString(history, mapper.writeValueAsString(kept) + "\n", StandardCharsets.UTF_8);
		} catch (IOException ex) {
			System.err.println("The migrations applied could not be kept: " + ex.getMessage());
			return NOT_READ;
		}
		return status;
	}

	/**
	 * Obtains the migrations last read from AWS as applied to the database that
	 * is live, or <code>null</code> when they could not be read.
	 */
	private static List<Map<String, Object>> appliedRead(Path folder) {
		JsonNode history = read(folder.resolve(WORK_FOLDER).resolve(HISTORY_FILE));
		String status = historyStatus(history);
		if (DATABASE_LIVE.equals(status)) {
			return applied(history);
		}
		return NO_DATABASE.equals(status) ? List.of() : null;
	}

	/**
	 * Name of a migration's file, so one named in the history is only ever a
	 * file of the migrations' folder.
	 */
	private static final java.util.regex.Pattern MIGRATION_FILE = java.util.regex.Pattern
			.compile("V[0-9][A-Za-z0-9_.-]*\\.sql");

	/**
	 * <p>
	 * Puts on {@link Git#MAIN} the migrations of a release branch being let go
	 * that are applied to the database that is live, as read from its history
	 * now, so a release that failed after migrating leaves them for the next.
	 * {@link #LIVE_FILE} on {@link Git#MAIN} then names them, so prototyping
	 * keeps them too. The rest of the change goes back to prototyping as
	 * before.
	 * <p>
	 * Anything that stops them being kept is only told, as the next release's
	 * check finds them missing.
	 *
	 * @param branch Release branch, or where it was fetched to.
	 * @param id     Identifier of the change whose release it is.
	 */
	private void keepApplied(Path folder, Git git, String branch, String id) {
		if (!git.has(branch, MIGRATIONS)) {
			return;
		}
		if (!DATABASE_LIVE.equals(this.readHistory(git, folder))) {
			return;
		}
		List<Map<String, Object>> read = appliedRead(folder);
		try {
			for (Map<String, Object> applied : read) {
				String script = String.valueOf(applied.get("script"));
				String path = MIGRATIONS + "/" + script;
				if (!MIGRATION_FILE.matcher(script).matches() || git.has(Git.MAIN, path) || !git.has(branch, path)) {
					continue;
				}
				String message = "Keep the migration " + script + ", applied by the release of the change " + id;
				this.commitOnMain(folder, git, path, git.read(branch, path), message);
			}
			this.commitLiveOnMain(folder, git, null, read, "The database that is live is at " + level(read));
		} catch (IOException | Git.GitException ex) {
			System.err.println("The migrations applied could not be kept on main: " + ex.getMessage());
		}
	}

	/**
	 * Names the last migration applied, for a commit's message.
	 */
	private static String level(List<Map<String, Object>> applied) {
		return ((applied == null) || applied.isEmpty()) ? "no migration"
				: String.valueOf(applied.get(applied.size() - 1).get("script"));
	}

	/**
	 * Commits a file onto {@link Git#MAIN}, whichever branch the project is on.
	 */
	private void commitOnMain(Path folder, Git git, String path, String content, String message)
			throws IOException, Git.GitException {
		Path file = Files.createTempFile("officeassistant-main", ".tmp");
		try {
			Files.writeString(file, content, StandardCharsets.UTF_8);
			if (Git.MAIN.equals(git.branch())) {
				Path target = folder.resolve(path);
				Files.createDirectories(target.getParent());
				Files.copy(file, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				git.commitFile(path, message, this.author(Person.OFFICEASSISTANT));
			} else {
				git.commitOnto(Git.MAIN, path, file, message, this.author(Person.OFFICEASSISTANT));
			}
		} finally {
			Files.deleteIfExists(file);
		}
	}

	/**
	 * Commits {@link #LIVE_FILE} onto {@link Git#MAIN}, when what it holds
	 * changes, whichever branch the project is on.
	 *
	 * @param address Where the application is live, or <code>null</code> to
	 *                keep it as it was.
	 * @param applied Migrations applied to the database that is live, or
	 *                <code>null</code> to keep them as they were.
	 */
	private void commitLiveOnMain(Path folder, Git git, String address, List<Map<String, Object>> applied,
			String message) throws IOException, Git.GitException {
		String was = git.read(Git.MAIN, LIVE_FILE);
		String content = liveContent(was, address, applied);
		if ((content != null) && !content.equals(was)) {
			this.commitOnMain(folder, git, LIVE_FILE, content, message);
		}
	}

	/**
	 * Judges the security stage: the attack covers every endpoint, each fix has
	 * its test, and the findings at or above the severity followed up, the
	 * AI's and the tools', are fixed. The tools' findings below it are kept.
	 */
	private String judgeSecurity(Git git, Path folder, Path changeFolder) throws Git.GitException {
		this.followUp = List.of();
		JsonNode report = read(changeFolder.resolve(SECURITY_FILE));
		if (!isReport(report)) {
			return NO_REPORT;
		}
		if (!git.changed("HEAD", TESTS, false).isEmpty()) {
			return TESTS_CHANGED;
		}
		// A fix may change what is kept, after clean code checked it
		String keeps = this.kept(git, folder);
		if (keeps != null) {
			return keeps;
		}
		List<String> endpoints = endpoints(folder);
		// With no way of signing in, nobody is signed in to attack as
		Map<String, Set<String>> users = isSigningIn(folder) ? seedUsers(folder) : Map.of();
		Set<String> missing = new java.util.LinkedHashSet<>(notAttacked(report, endpoints, users));
		missing.addAll(notMade(report, endpoints, users,
				requests(folder.resolve(WORK_FOLDER).resolve(REQUESTS_FILE))));
		this.missingAttacks = List.copyOf(missing);
		if (!missing.isEmpty()) {
			// Only endpoints and seed users, kept in the container's log, so why it is attacked again is seen
			System.err.println("Attacks missing: " + String.join("; ", missing));
			return NOT_ATTACKED;
		}
		for (JsonNode finding : report.path("findings")) {
			if (finding.path("fixed").booleanValue() && !isTest(folder, finding.path("test").asString(""))) {
				return NO_TEST;
			}
		}
		String checked = this.checked(git, true, git.mergeBase(Git.MAIN, "HEAD"), changeFolder);
		if (!PASSED.equals(checked)) {
			return checked;
		}
		Map<String, Object> security = (this.lastChecked == null) ? null : this.lastChecked.security();
		if ((security == null) || !(security.get("findings") instanceof List<?> found)) {
			// Secrets not looked for, so not released
			return CHECK_FAILED;
		}

		// Only the findings that matter are followed up, the rest kept
		List<String> toFix = new java.util.ArrayList<>();
		for (JsonNode finding : report.path("findings")) {
			if (!finding.path("fixed").booleanValue()
					&& isAtLeast(finding.path("severity").asString(""), this.settings.followUp())) {
				toFix.add(finding.path("severity").asString() + ": " + finding.path("issue").asString() + " ("
						+ finding.path("where").asString() + ")");
			}
		}
		List<Map<String, Object>> kept = new java.util.ArrayList<>();
		for (Object each : found) {
			if (each instanceof Map<?, ?> finding) {
				String severity = String.valueOf(finding.get("severity"));
				String where = finding.get("file") + ":" + finding.get("line");
				if (isAtLeast(severity, this.settings.followUp())) {
					toFix.add(severity + ": " + finding.get("message") + " (" + where + ")");
				} else {
					Map<String, Object> keep = new LinkedHashMap<>();
					for (String key : List.of("source", "rule", "file", "line", "severity", "message")) {
						keep.put(key, finding.get(key));
					}
					kept.add(keep);
				}
			}
		}
		if (!toFix.isEmpty()) {
			this.followUp = toFix;
			return NOT_FIXED;
		}
		Map<String, Object> recorded = new LinkedHashMap<>();
		recorded.put("version", SECURITY_FOUND_VERSION);
		recorded.put("findings", kept);
		try {
			Files.writeString(changeFolder.resolve(SECURITY_FOUND_FILE),
					mapper.writerWithDefaultPrettyPrinter().writeValueAsString(recorded) + "\n", StandardCharsets.UTF_8);
		} catch (IOException ex) {
			System.err.println("What the security tools found could not be kept: " + ex.getMessage());
		}
		return PASSED;
	}

	/**
	 * Determines whether a severity is at or above another.
	 *
	 * @param severity  Severity.
	 * @param threshold Severity to be at or above.
	 * @return <code>true</code> when it is. An unknown severity is.
	 */
	static boolean isAtLeast(String severity, String threshold) {
		int index = SEVERITIES.indexOf(severity);
		// Unknown taken as severe, so it is never quietly let through
		return (index < 0) || (index <= SEVERITIES.indexOf(threshold));
	}

	/**
	 * Lists the endpoints of the application's API, from the paths in each
	 * module's <code>officefloor/rest</code>, such as
	 * <code>GET /api/orders/{id}</code> for
	 * <code>api/orders/{id}.GET.yml</code>.
	 *
	 * @param folder Project's folder.
	 * @return Endpoints, sorted.
	 */
	static List<String> endpoints(Path folder) {
		java.util.TreeSet<String> endpoints = new java.util.TreeSet<>();
		try (Stream<Path> files = Files.walk(folder, 12)) {
			files.filter(Files::isRegularFile).forEach((file) -> {
				Path relative = folder.relativize(file);
				for (Path part : relative) {
					if (NOT_SOURCE.contains(part.toString())) {
						return;
					}
				}
				String path = relative.toString().replace('\\', '/');
				int api = path.indexOf(API_FOLDER + "/");
				if (api < 0) {
					return;
				}
				String route = path.substring(api + API_FOLDER.length());
				for (String method : METHODS) {
					String ending = "." + method + ".yml";
					if (route.endsWith(ending)) {
						endpoints.add(method + " " + route.substring(0, route.length() - ending.length()));
					}
				}
			});
		} catch (IOException | java.io.UncheckedIOException ex) {
			System.err.println("The endpoints could not be listed: " + ex.getMessage());
		}
		return List.copyOf(endpoints);
	}

	/**
	 * Reads the seed users and their groups, from each pool in
	 * <code>seed/users</code>.
	 *
	 * @param folder Project's folder.
	 * @return Each user's groups, by user name.
	 */
	static Map<String, Set<String>> seedUsers(Path folder) {
		Map<String, Set<String>> users = new java.util.TreeMap<>();
		Path pools = folder.resolve(SEED_USERS);
		if (!Files.isDirectory(pools)) {
			return users;
		}
		try (Stream<Path> files = Files.list(pools)) {
			for (Path pool : files.filter((file) -> file.toString().endsWith(".json")).sorted().toList()) {
				JsonNode read = read(pool);
				if ((read == null) || !read.isObject()) {
					continue;
				}
				for (Map.Entry<String, JsonNode> user : read.properties()) {
					Set<String> groups = new java.util.TreeSet<>();
					for (JsonNode group : user.getValue().path("groups")) {
						if (group.isString()) {
							groups.add(group.stringValue());
						}
					}
					users.computeIfAbsent(user.getKey(), (name) -> new java.util.TreeSet<>()).addAll(groups);
				}
			}
		} catch (IOException ex) {
			System.err.println("The seed users could not be read: " + ex.getMessage());
		}
		return users;
	}

	/**
	 * Determines whether the application running has a way of signing in a seed
	 * user, as OfficeBuild's <code>run</code> describes it in its
	 * <code>signIns</code>. Not known is taken as signing in, so every role is
	 * still attacked.
	 *
	 * @param folder Project's folder.
	 * @return <code>false</code> only when the run lists no sign in.
	 */
	static boolean isSigningIn(Path folder) {
		try {
			String module = net.officefloor.build.mcp.Project.find(folder).getModule();
			Path run = folder.resolve(module).normalize().resolve("target").resolve("officebuild").resolve("run")
					.resolve(Application.RUN_FILE);
			JsonNode described = Files.isRegularFile(run) ? read(run) : null;
			JsonNode signIns = (described == null) ? null : described.path("signIns");
			return (signIns == null) || !signIns.isArray() || !signIns.isEmpty();
		} catch (Exception ex) {
			return true;
		}
	}

	/**
	 * Lists the attacks missing for every endpoint to be attacked signed out,
	 * and as a seed user holding each role.
	 *
	 * @param report    Content of {@link #SECURITY_FILE}, already valid.
	 * @param endpoints Endpoints.
	 * @param users     Each seed user's groups.
	 * @return Each endpoint and who to attack it as, such as
	 *         <code>GET /api/orders as boss</code>. Empty when none is missing.
	 */
	static List<String> notAttacked(JsonNode report, List<String> endpoints, Map<String, Set<String>> users) {
		Set<String> roles = new java.util.TreeSet<>();
		users.values().forEach(roles::addAll);
		Set<String> missing = new java.util.LinkedHashSet<>();
		for (String endpoint : endpoints) {
			Set<String> as = new java.util.HashSet<>();
			for (JsonNode attack : report.path("attacks")) {
				if (endpoint.equals(attack.path("endpoint").asString("").strip())) {
					as.add(attack.path("as").asString("").strip());
				}
			}
			if (!as.contains(SIGNED_OUT)) {
				missing.add(endpoint + " as " + SIGNED_OUT);
			}
			for (String role : roles) {
				if (as.stream().noneMatch((user) -> users.getOrDefault(user, Set.of()).contains(role))) {
					// The first seed user holding it, who may hold others missing too
					users.entrySet().stream().filter((user) -> user.getValue().contains(role)).map(Map.Entry::getKey)
							.sorted().findFirst().ifPresent((user) -> missing.add(endpoint + " as " + user));
				}
			}
		}
		return List.copyOf(missing);
	}

	/**
	 * Reads the requests the application answered, one JSON line each, as
	 * OfficeBuild records them: <code>method</code>, <code>path</code> as the API
	 * names it, <code>status</code>, and the signed in <code>user</code> with
	 * their <code>groups</code>.
	 *
	 * @param file File of the requests.
	 * @return Requests, empty when none.
	 */
	static List<JsonNode> requests(Path file) {
		List<JsonNode> requests = new java.util.ArrayList<>();
		if (!Files.isRegularFile(file)) {
			return requests;
		}
		try {
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
				try {
					JsonNode request = mapper.readTree(line);
					if ((request != null) && request.isObject()) {
						requests.add(request);
					}
				} catch (RuntimeException ex) {
					// Not a request, such as a line cut short as the application stopped
				}
			}
		} catch (IOException ex) {
			System.err.println("The requests could not be read: " + ex.getMessage());
		}
		return requests;
	}

	/**
	 * Lists the attacks reported on endpoints of the API that were never made,
	 * as the requests the application answered show: one to the endpoint, signed
	 * out or as the user it was tried as. Attacks on anything else, such as a
	 * page, are not answered by the API, so are not looked for.
	 *
	 * @param report    Content of {@link #SECURITY_FILE}, already valid.
	 * @param endpoints Endpoints of the API.
	 * @param users     Each seed user's groups.
	 * @param requests  Requests the application answered.
	 * @return Each endpoint and who it was reported attacked as. Empty when
	 *         every attack was made.
	 */
	static List<String> notMade(JsonNode report, List<String> endpoints, Map<String, Set<String>> users,
			List<JsonNode> requests) {
		Set<String> missing = new java.util.LinkedHashSet<>();
		for (JsonNode attack : report.path("attacks")) {
			String endpoint = attack.path("endpoint").asString("").strip();
			if (!endpoints.contains(endpoint)) {
				continue;
			}
			int space = endpoint.indexOf(' ');
			String method = endpoint.substring(0, space);
			String path = endpoint.substring(space + 1);
			String as = attack.path("as").asString("").strip();
			boolean isMade = requests.stream()
					.anyMatch((request) -> method.equalsIgnoreCase(request.path("method").asString(""))
							&& path.equals(request.path("path").asString(""))
							&& (SIGNED_OUT.equals(as) ? !request.path("user").isString()
									: as.equals(request.path("user").asString(""))));
			if (!isMade) {
				// Who it names is only repeated when known, never the report's own text
				missing.add(endpoint + " as " + ((SIGNED_OUT.equals(as) || users.containsKey(as))
						? as + ", which was reported but never made"
						: "someone not in `" + SEED_USERS + "`, which was reported but never made, so remove it"));
			}
		}
		return List.copyOf(missing);
	}

	/**
	 * Determines whether a test named by a finding is in <code>tests</code>.
	 */
	private static boolean isTest(Path folder, String test) {
		if (test.isBlank()) {
			return false;
		}
		Path tests = folder.resolve(TESTS).toAbsolutePath().normalize();
		Path named = folder.resolve(test.strip()).toAbsolutePath().normalize();
		return named.startsWith(tests) && Files.isRegularFile(named);
	}

	/**
	 * Checks with OfficeBuild's <code>check</code>.
	 *
	 * @param isQuality    Whether to check the quality of the code.
	 * @param since        Commit the lines changed since are measured, or
	 *                     <code>null</code> to not measure.
	 * @param changeFolder Change's folder, to record what was measured in, or
	 *                     <code>null</code>.
	 * @return {@link #PASSED}, {@link #QUALITY_FAILED} or {@link #CHECK_FAILED}.
	 */
	private String checked(Git git, boolean isQuality, String since, Path changeFolder) {
		// The change's own folder only says what was done, so is never checked
		String files = git.workingTree(Change.CHANGES);
		Passed passed = this.lastPassed;
		if ((files != null) && (passed != null) && files.equals(passed.files()) && (isQuality == passed.isQuality())
				&& Objects.equals(since, passed.since())) {
			System.err.println("Checked already, with nothing changed since, so not checked again");
			this.lastChecked = passed.checked();
			if ((since != null) && (changeFolder != null)) {
				recordQuality(changeFolder, passed.checked().coverage());
			}
			return PASSED;
		}
		if ((files != null) && (passed != null) && !files.equals(passed.files())) {
			// Only names of files, kept in the container's log, so why it was checked again is seen
			try {
				List<String> changed = git.changedBetween(passed.files(), files);
				System.err.println("Checked again, as files changed since the last check: "
						+ String.join(", ", changed.subList(0, Math.min(changed.size(), 10)))
						+ ((changed.size() > 10) ? " and " + (changed.size() - 10) + " more" : ""));
			} catch (Git.GitException ex) {
				// Checked all the same
			}
		}
		Checked checked = this.checker.check(isQuality, since);
		String status = (checked == null) ? CHECK_FAILED : checked.status();
		if (CHECK_FAILED.equals(status)) {
			// Once more, as a test may hiccup, such as a page timing out, and a try
			// is never lost to it. A real failure fails again. Quality is always
			// the same, so is not checked again.
			this.doing(CHECKING_AGAIN);
			checked = this.checker.check(isQuality, since);
			status = (checked == null) ? CHECK_FAILED : checked.status();
			this.doing(CHECKING);
		}
		this.lastChecked = checked;
		if (CHECKED.equals(status)) {
			// As the check left them, as building makes some, such as the front end's client of the API
			String checkedFiles = git.workingTree(Change.CHANGES);
			this.lastPassed = (checkedFiles == null) ? null : new Passed(checkedFiles, isQuality, since, checked);
			if ((since != null) && (changeFolder != null)) {
				recordQuality(changeFolder, checked.coverage());
			}
			return PASSED;
		}
		return (isQuality && QUALITY_FAILED.equals(status)) ? QUALITY_FAILED : CHECK_FAILED;
	}

	/**
	 * Records how much of the change the tests ran in {@link #QUALITY_FILE}, for
	 * final review. Only recorded, so never fails the stage.
	 *
	 * @param changeFolder Change's folder.
	 * @param coverage     As OfficeBuild's <code>check</code> answered it, or
	 *                     <code>null</code>.
	 */
	static void recordQuality(Path changeFolder, Map<String, Object> coverage) {
		Map<String, Object> recorded = new LinkedHashMap<>();
		if ((coverage != null) && "measured".equals(coverage.get("status"))) {
			recorded.put("status", "measured");
			for (String side : List.of("backEnd", "frontEnd")) {
				Map<String, Object> figure = new LinkedHashMap<>();
				if (coverage.get(side) instanceof Map<?, ?> given) {
					figure.put("lines", count(given.get("lines")));
					figure.put("covered", Math.min(count(given.get("covered")), count(given.get("lines"))));
				} else {
					figure.put("lines", 0);
					figure.put("covered", 0);
				}
				recorded.put(side, figure);
			}
		} else {
			recorded.put("status", "not_measured");
		}
		Map<String, Object> quality = new LinkedHashMap<>();
		quality.put("version", QUALITY_VERSION);
		quality.put("coverage", recorded);
		try {
			Files.createDirectories(changeFolder);
			Files.writeString(changeFolder.resolve(QUALITY_FILE), mapper.writerWithDefaultPrettyPrinter()
					.writeValueAsString(quality) + "\n", StandardCharsets.UTF_8);
		} catch (IOException ex) {
			System.err.println("How much of the change its tests ran could not be recorded: " + ex.getMessage());
		}
	}

	private static int count(Object value) {
		return (value instanceof Number number) ? Math.max(0, number.intValue()) : 0;
	}

	/**
	 * Determines whether the AI's reason a change needs no new test is valid.
	 *
	 * @param noTests Content of {@link #TESTS_FILE}, or <code>null</code>.
	 * @return <code>true</code> if valid.
	 */
	static boolean isNoTests(JsonNode noTests) {
		return (noTests != null) && noTests.isObject() && (noTests.path("version").asInt(-1) == TESTS_VERSION)
				&& NO_TESTS_REASONS.contains(noTests.path("reason").asString(""));
	}

	/**
	 * Determines whether the AI's summary of the change is valid.
	 *
	 * @param summary Content of {@link #RELEASE_FILE}, or <code>null</code>.
	 * @return <code>true</code> if valid.
	 */
	static boolean isSummary(JsonNode summary) {
		return (summary != null) && summary.isObject() && (summary.path("version").asInt(-1) == RELEASE_VERSION)
				&& summary.path("summary").isString() && !summary.path("summary").stringValue().isBlank();
	}

	/**
	 * Determines whether the security report is valid. Whether each finding is
	 * fixed is judged after.
	 *
	 * @param report Content of {@link #SECURITY_FILE}, or <code>null</code>.
	 * @return <code>true</code> if valid.
	 */
	static boolean isReport(JsonNode report) {
		if ((report == null) || !report.isObject() || (report.path("version").asInt(-1) != SECURITY_VERSION)
				|| !report.path("attacks").isArray() || !report.path("findings").isArray()) {
			return false;
		}
		for (JsonNode attack : report.path("attacks")) {
			if (!attack.isObject() || !isText(attack.path("endpoint")) || !isText(attack.path("as"))
					|| !isText(attack.path("tried")) || !ATTACK_OUTCOMES.contains(attack.path("outcome").asString(""))) {
				return false;
			}
		}
		for (JsonNode finding : report.path("findings")) {
			if (!finding.isObject() || !isText(finding.path("issue")) || !finding.path("where").isString()
					|| !SEVERITIES.contains(finding.path("severity").asString("")) || !finding.path("fixed").isBoolean()
					|| !(finding.path("test").isMissingNode() || finding.path("test").isString())) {
				return false;
			}
		}
		return true;
	}

	private static boolean isText(JsonNode node) {
		return node.isString() && !node.stringValue().isBlank();
	}

	/**
	 * Reads a file the AI wrote.
	 *
	 * @return Its JSON, or <code>null</code> when missing, too large, or not
	 *         JSON.
	 */
	private static JsonNode read(Path file) {
		try {
			if (!Files.isRegularFile(file) || (Files.size(file) > MAX_FILE)) {
				return null;
			}
			return mapper.readTree(Files.readString(file, StandardCharsets.UTF_8));
		} catch (IOException | RuntimeException ex) {
			return null;
		}
	}

	/**
	 * Goes back to prototyping: the release branch and the tests stage's commit
	 * are removed, so the prototype is as it was.
	 */
	private void goBack(Git git, Path folder, String id) throws Git.GitException, IOException {
		String changeBranch = Change.BRANCH + id;
		String releaseBranch = Change.RELEASE_BRANCH;
		git.resetTo("HEAD");
		if (!changeBranch.equals(git.branch())) {
			git.switchTo(changeBranch);
		}
		if (git.hasBranch(releaseBranch)) {
			git.deleteBranch(releaseBranch);
		}
		git.resetTo(git.trailers(TRAILER, "-1", "HEAD").contains(Stage.TESTS.id()) ? "HEAD~1" : "HEAD");
		Path work = folder.resolve(WORK_FOLDER);
		if (Files.isDirectory(work)) {
			try (Stream<Path> paths = Files.walk(work)) {
				for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(path);
				}
			}
		}
	}

	/**
	 * Obtains the author of a commit made for the person.
	 */
	private Git.Author author(String maker) {
		return new Git.Author(this.person.name(), this.person.email(maker));
	}

}
