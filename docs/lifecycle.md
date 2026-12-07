# The life of an application

How a person goes from an idea to an application live on AWS, and on to its next change.
This is the plan. Nothing here is built yet, except where Status says so.

The flow is led by feedback.
Each stage does only what that stage needs.
While the person shapes a change, the AI writes no tests: the person tries a working application and says what to change.
Tests, tidying and security come once, in the release, after the person is happy.

## The states

OfficeAssistant is always in one of these states, known from the application's Git status, never from the AI's words.

| State | Means | What the person sees |
| --- | --- | --- |
| New | The first change of a new project, with its questions not yet answered | Questions about what to build |
| Gathering | A change after a release, with its questions not yet answered | Questions about the new feature or the fix |
| Prototyping | A change is under way, with its questions answered, not released | The application running, and the prompt |
| Releasing | The person is happy, and the release run is going | A progress bar, no prompt, and Cancel. When paused, what to do, Carry on and Cancel |
| Final review | The release candidate is running for a last look | The application running, and a choice to release or ask for a fix |
| Going live | The release is deploying to AWS | A progress bar |
| Released | The last change is live, with nothing under way | Suggestions from how people use it, what it costs, and the prompt |

## Usage metrics

The aim is not only to build software, but an IT solution that grows with the business.
So every application records how it is used, from its first start while prototyping, and on once it is live.
Usage metrics are central to every stage:

* **While prototyping,** the application records how the person uses it as they try each change. The metrics are tied to the prompt whose change the person was trying, so the AI can tell what the person did after each change. The AI reviews this to help shape the next change.
* **In the release run,** the AI writes the tests from what the person asked for and from what they did after each change. When several features were added, the AI sees what the person looked at for each, and writes a test that confirms each one keeps working.
* **Once live,** recording carries on. A small business has few visitors, so this real usage is what lets the AI give the person useful feedback and suggest improvements.

The same recording works on AWS Emulator and on AWS, so it is part of every application, not added for each one.
It is an OfficeCloud part, in the template from its first release: a small script in the front end sends each event to `/api/alive`, and the back end writes it as a structured log line to CloudWatch Logs. OfficeCloud's Vite plugin adds the script to every page, and `UsageEndpoint` writes each line.
Ad blockers stop requests to paths and scripts named for metrics, analytics or tracking, so neither the path nor the script uses those words.
Nothing new is deployed for it, as Lambda already sends its logs there, and a small business stays well inside the free 5 GB a month.
The AI reads the metrics with Logs Insights queries, charged per GB scanned, cents at this size. They are kept for 30 days, as long as the function's other logs, then deleted by themselves. A small business changes its application often, and mostly cares about the last month.

While prototyping, the lines go to the AWS Emulator's log group for the function, as Lambda's would, so the AI's Logs Insights queries are the same locally and live.
The person always tries the application as the last prompt built it, so what they do belongs to that prompt:

* **During a change,** to the change's last prompt that built, such as `changes/<change>/0003.json`.
* **Before a change's first prompt,** such as while its questions are worked through, the application is still the one released. So what is tried belongs to the last prompt of the change released before it.
* **Before anything is released,** the application is the template, which counts as the first change's prompt `0000`.

Each line is kept beside its prompt, in a file named for it, such as `changes/<change>/0003.usage.jsonl`. As the person tries prompt 3's change after it is committed, its usage is committed with the next prompt's change, or with the release. Prompt files are only ever added to, so a released change's folder gains only usage, never a change to what it held.
The run tool adds the change and the prompt to each line, as `change` and `prompt`, so a query can ask what was done after any one prompt.
Each start removes what the application deployed to the emulator before, as it is removed from AWS, then deploys it again, so the seed data is loaded afresh and its log group starts empty. So after each start the usage of the change, and of the prompt the change started from, is put back into the log group. The AI sees everything tried during the change, and the release run reads the same files.

The metrics identify no one. They record pages, actions, paths through the application, timings, where people give up, and errors.
A visit is linked only by a random id that changes each visit.
No IP address, name, email or content is kept, so the business needs no consent banner for them in most places.

## Opening OfficeAssistant

OfficeAssistant reads the application's Git status and picks the state.

Each change is made on a branch of its own, started from `main`, such as `change/2026-12-05T10-15-00Z`. So the point the branch leaves `main` is the code before prototyping, which the clean code starts from in the release run. It is found from Git each time, never kept as a commit id, so rewriting the commits before the first push, in [Who made each change](#who-made-each-change), never loses it.

The states are read from Git and from files OfficeAssistant knows, never from the AI's words:

| State | Git shows |
| --- | --- |
| New | Never released, and the change has no `requirements.json` |
| Gathering | Released before, and the change has no `requirements.json` |
| Prototyping | On a change's branch with its `requirements.json` |
| Released | On `main`, with nothing to commit, and a change's folder, `changes/<change>`, on `main` |

A change's folder is made only on its branch, so one on `main` means a change was released. Merging the branch to `main` is what releases it, so what the folder holds is never read to know.
Releasing, Final review and Going live are added with the release run, final review and going live.

* **No application.** The first time, OfficeAssistant seeds a project from the template at once, named `my-application`, while the page shows a progress bar. It makes the project a Git repository, commits the template on `main`, and starts the first change's branch. It is New, and the questions start.
* **A change under way.** There are changes not yet merged to `main`, on disk or on the change's branch. It is New or Gathering while the questions are still being answered, and Prototyping after. While prototyping, the application is started with its seed data. The AI is asked for the next steps of the change, and OfficeAssistant shows them, so the person carries on where they left off.
* **Clean, as just released.** Everything is merged to `main`. It is Released. The application is started with its seed data. The live usage metrics are drawn from AWS, and the AI suggests improvements from them. The person chooses those, or describes something new, which starts a new change, in Gathering.

## Requirements gathering

Every change starts with questions, before anything is built. There are two sets:

* **A new project.** Its first change starts from nothing, so its questions draw out the whole project: what the business does, who will use the application, and what it must do. They are fuller than a change's, but never so many that they put the person off the first time.
* **A change.** Every change after the first release, whether something new or a fix. The application already gives the context, so the questions are few and light. The AI skips any the request or the application already answers, which for a small fix may be all of them.

OfficeAssistant knows the set from Git: the new project set until the first release, then the change set. The person never chooses.

The AI asks the questions, guided by them. It asks each in plain words, and asks again when an answer is vague, until it understands.
The person never has to start them. When a conversation opens on a change still being asked its questions, with nothing the person asked for carried into it, OfficeAssistant opens it for them with the fixed words `Ask me your first question.`, which it never shows, and the AI asks the first question. Its `AGENTS.md` section says so.
Prototyping goes on gathering requirements, from how the person tries each change. The questions only give the change a clear start.

### The questions

The questions are downloaded, so they can be improved without a release of OfficeAssistant.
They are in OfficeBootstrap's `site/questions.json`, published with its configuration at `https://bootstrap.officefloor.net/questions.json`. The configuration gives OfficeAssistant the address.
Each set holds its questions, and its guidance for the AI on how to work through them, as the two are changed together.
The file has a format version, so a later format can be read only by an OfficeAssistant that knows it.

OfficeAssistant downloads them when a change starts, sending nothing about the person, and keeps the last copy in its settings folder for when the computer is offline.
Locally, the configuration points at `site/questions.json` on the computer, so a change to the questions is tried without publishing it.

When a change starts, OfficeAssistant writes the set's guidance into a marked section of the application's `AGENTS.md`, and the questions into the change's folder, `changes/<change>/questions.json`.
Both are committed as the change starts, so the history shows which questions and guidance each change followed.

### Requirements

Once the questions are worked through, the AI writes `changes/<change>/requirements.json`: the format's version, the set, and each question asked with the person's answer, in their words, with the AI's short summary.
For a new project every question needs an answer, which OfficeAssistant checks. For a change, the questions the AI skipped are marked as skipped.
OfficeAssistant names the person who gave the answers. This is the point the first build starts.
OfficeAssistant then commits it, and starts a new conversation with the AI for prototyping, which reads the requirements from the file.

The first application is already seeded, with the name `my-application`, so the person starts at once and never has to choose between projects.
One of the new project questions asks its name. Once the requirements are written, the project is renamed from the person's answer, in lower case with hyphens, such as `Cake Orders` into `cake-orders`, unique among the person's applications.
That name names everything deployed for it in AWS, so it is renamed only before the first release.
Renaming moves the project's folder, which is why prototyping starts a new conversation, in the folder's new place.

### Projects

Each application is a project, a folder in the work folder.
A small business owner rarely needs more than one, so the projects stay hidden until the first is renamed.
Then the menu at the top right lists every project, with the one worked on marked, and offers Start new project.
Starting a second project asks the person for its name, as by then they know enough to choose one. OfficeAssistant turns the words typed into a name, such as `Flower Shop` into `flower-shop`, and shows it before starting. Its questions then skip asking the name, and it is not renamed.
Choosing another project starts OfficeBuild's MCP server again in its folder, and a new conversation with the AI in it.

## Prototyping

Prototyping is a loop, repeated until the person is happy:

1. The person types or speaks a prompt.
2. The application keeps running as the person left it, so the AI can see and work its window. Changing the code changes nothing that runs.
3. The AI changes the code, and builds it with OfficeBuild. Building first stops the application, and its window closes, so the person sees it is being built.
4. Once the AI's turn ends, the application is started again, with its seed data loaded, and its window opens again where it was. If the turn changed none of its files, it is left running as it was, and what the person does still belongs to the prompt it was started for.
5. The person tries the change, and says what to change next.

Prototyping is for the person's feedback, not for complete correctness, so each turn must be quick. The person trying the change is what checks it. The AI may write a small test to confirm something for itself, but it does not run every test, as that slows each turn. So while prototyping, OfficeBuild's MCP server builds without running the tests, and does not offer `check`. The release run tests the change, once the person is happy. Tests may join prototyping later, if they can be kept quick enough for the person to get feedback promptly.

### The application's window

The application runs on AWS Emulator inside OfficeAssistant's container.
OfficeAssistant shows it in a browser of its own in that container, on the person's screen through xpra.
So OfficeAssistant fully controls the window: it closes it once the application stops to be built, and opens it again once the application runs, in the same place and size where xpra allows.

How it runs:

* **AWS Emulator** is installed in OfficeAssistant's image from its Linux package, the latest release when the image is built, with telemetry off. It runs inside the container on loopback, port 9497 for the application being tried and 9597 for its black box tests, never reachable from outside it. It is one program of 1.3 GB, about 376 MB to download, so the image grows from 1.7 GB to 3.1 GB. It starts in under a second, using about 370 MB of memory.
* **The emulator does not run Java functions,** and the container has no Docker for AWS's Lambda image. So the application's function runs in a JVM of its own in the container, behind the local function URL OfficeCloud already has, `LocalFunctionUrl`, serving the built front end on the same HTTPS address, as CloudFront does. It reaches the emulator through `AWS_ENDPOINT_URL`, with the run's keys, as on Lambda. It trusts a copy of the JDK's certificates with the emulator's added, through `JAVA_TOOL_OPTIONS`, so its calls to other sites are still trusted.
* **OfficeBuild's `run` tool** does each start, with fixed statuses: build, ensure the emulator is running, remove what the application deployed to it before, deploy the application's stacks to it, load the seed data, put back the change's usage lines, then start the application. OfficeAssistant tells it which prompt's change is running. It deploys only what the function uses, such as its log group and role, and later its tables and buckets. The hosting, which `LocalFunctionUrl` takes the place of, is left out: the function, its URL and permissions, CloudFront, the front end's bucket, and the stacks of `us-east-1`. Each part marks the resources it describes that are left out when run locally, so OfficeBuild holds no list of its own. The assembled stacks are plain CloudFormation, without the stand ins OfficeCloud's tests attach while compiling, so the run never needs them. This is the deployer's emulator mode, which OfficeCloud's `docs/aws-emulator.md` names as still to come. While it runs, each line the application writes goes to the function's log group, and each usage line also to the usage file of the prompt being tried, with that prompt named in the line.
* **OfficeAssistant** decides when. It leaves the application running while the AI works, until OfficeBuild's MCP server stops it to build, which OfficeAssistant sees as it no longer answers, so closes its window. It starts it once the AI's turn ends, unless it is still running and the turn changed none of its files, outside `changes`. So a change the AI made but never built is still tried. `GET /api/application` gives its state, `stopped`, `starting`, `running` or `failed` with a fixed reason, such as `build_failed`. The page shows a progress bar while it starts, and says plainly when it could not. The release button needs it running.
* **The window** is Chromium with a profile of its own, opened on the application's address, trusting only the application's own certificate. The first time, it opens in the middle of the person's main screen, large enough to use, over OfficeAssistant's page, as the person mostly listens to the assistant then. It is scaled as the person's desktop scales, which xpra knows but Chromium is not told, so it is not small on a screen of many pixels. Its place and size are read from the container's display before it closes, and given when it opens again, less the window's frame, so it does not creep each time.
* **The window shows from the start,** so the person sees windows appear on their screen, which confirms the display works. Until there is an application to try, such as while a new project's questions are asked or the first project is set up, it says the application will be shown in a window like it. If the application can not start, it says the application has technical issues, and asks the person to have OfficeAssistant fix it. A notice closes as a build starts, as the application's window does, which OfficeAssistant sees as the AI starts OfficeBuild's `build`, `check` or `run`. So the application's window comes next. An application already built is shown at once, with no notice. Each time the person's xpra client connects, the display tells OfficeAssistant, through `POST /api/application/display`, so the window shows on their screen, opening again should they have closed it.
* **On Linux with Wayland,** the xpra client is never told where the desktop put its window, so a window opens again the right size but centred. Run through XWayland, with `GDK_BACKEND=x11`, it is told, and the window opens again in place. So OfficeBootstrap starts the xpra client that way on Linux. Mac and Windows are tried in the Level 2 verification.
* **The AI** reads the usage lines through OfficeBuild's MCP server, with a `usage` tool running a Logs Insights query. Locally it asks the emulator. Once live, it asks AWS.
* **The AI sees and works the window.** The window's Chromium listens for remote debugging on `127.0.0.1:9222`, inside the container only, never published. Playwright's MCP server, `@playwright/mcp`, at a fixed version in the image, attaches to it. OfficeBuild's MCP server passes a few of its tools to the AI, named `window.<tool>`: `browser_snapshot` gives the page's text and controls as the person sees them, so the AI can answer "what am I looking at?", and `browser_click`, `browser_type`, `browser_fill_form`, `browser_select_option`, `browser_press_key`, `browser_wait_for`, `browser_navigate_back`, `browser_console_messages` and `browser_navigate` let it act a little, such as signing in as a seeded user to show the person. `browser_navigate` goes only to the application on this computer. None of the others is offered, such as running code in the page. Each works only while the window is open, answering `window_not_open` otherwise, and never for a deployed application. The AI only ever types a seeded user's password, which is development data, never a real person's.

No tests are written while prototyping. The focus is a working application the person can try.

Once a prompt's change builds and the application starts, OfficeAssistant commits it to the change's branch by itself.
So nothing is lost, each prompt is a step that can be undone, and the person never needs to save.
The commits stay on the person's computer until the first release sets up where the code is kept.

### Who made each change

The AI makes the changes, but a person asked for each, so every commit is made under the person, with the AI named in its email.
OfficeBootstrap reads who is running it from the system, their login and their full name where the system gives one, and gives both to OfficeAssistant.

* **The author's name** is the person's full name, or their login when the system gives no name.
* **The author's email** is `<login>-<ai>@officefloor`, such as `daniel-claude@officefloor`, with the AI making that commit. It can receive no mail, so the person is never asked for an address, and never wonders whether it means sales emails.

The records in `changes/` name the person too: the requirements, and each prompt.

The person signs in to where the code is kept at the first release. Before the first push, OfficeAssistant changes the email on every commit not yet pushed, to the email of that sign in. Nothing has left the computer yet, so changing the commits is safe. From then on each commit uses that email at once, and a pushed commit is never rewritten, so a team sharing the code never sees its history change.

Signing in to OfficeAssistant itself may come later. It would only change where the person is read from.

### Seed data

The application starts with data, so the person can try it as their customers would.
The AI writes and updates the seed data while prototyping. It is kept in the application's `seed` folder, and committed with the change:

* The users who can sign in.
* The database's records.
* The files and pictures in S3.

Each start loads it afresh, so every try begins the same way.
Each OfficeCloud part that holds data loads its own seed data, after the application's stacks are deployed to the emulator, from a folder of `seed` named for it. The key value store is first: `seed/store/<table>.json`, each key with its fields. Sign in is next: `seed/users/<user pool>.json`, each user name with its password and groups, made ready to sign in. Its passwords are development data, for trying the application only, never a real person's, as seed data never leaves the emulator. Storage and the database follow, each as it is first used. The database waits until the emulator runs JPA.
The black box tests take the seed data as their starting point, but keep their own copy, versioned with the tests. So a later change to the seed data, made while prototyping, never breaks a test.
Seed data is local only, never deployed to AWS. The live application starts empty, apart from its first administrator, made at the first release.
When a change alters how the application keeps its data, the AI changes the seed data to fit, as part of the same prompt. Most of all the database, whose tables follow the application's design: the AI changes the seed rows with the tables. If seed data fails to load, `run` answers the fixed status `seed_not_loaded`, with a message naming the file, the entry and what is wrong, such as a key whose field is not text, or a row naming a column the table no longer has. That message goes to the AI only, which corrects the seed data and runs again. The person sees a plain message that the sample data is being fixed.
What follows the application's design: the database's tables; the key value store's keys and fields, which are free text, so seed data never fails to load but can stop matching what the application reads; and the files kept in storage, by their paths. Sign in users are not: their shape is OfficeCloud's. Later, a new version of OfficeCloud may change how it keeps data itself, such as the key value store's attributes. Upgrading kept data then is still to be worked out.

## The release run

When the person is happy, they press **Changes good, release them**.
Further changes are locked, and the release run starts.
The person sees one progress bar, saying the change is being made safe to release.
The run goes on to its end, final review, or back to prototyping if a stage can not succeed, unless the person cancels it.

A large change is warned of first, as releasing it uses more of the person's AI allowance, and gives more to check in final review. The person can still release it. A large change is expected at times, such as a second release taking in much once the first has shown the application works, so it is only ever a warning. The size is the lines the prototype changes, leaving out `tests`, `seed`, `changes` and lock files. The size warned at is set in OfficeBootstrap's configuration.

1. **Tests.** The AI writes black box tests for the change, from what the person asked for and from the usage metrics recorded while they tried it. Playwright tests try the web pages. API tests check the back end. All run against AWS Emulator, so they give the same result every time. Existing tests are updated where the change alters what they test. The new tests must pass. They must also test the change: run against the code as it was before the change, at least one must fail. Tests that pass either way test nothing of the change. A change that only alters how the application looks, such as colours, wording or placement, or only its configuration, may need no new test. The AI then says so in `changes/<change>/tests.json`, with a fixed reason, `looks_only` or `configuration_only`, and every existing test must still pass. Final review shows the person that no test was added, and why.
2. **Clean code.** Prototyping leaves churn, so the code is made again cleanly. A release branch is made from the commit before prototyping, and the AI applies the change to it, tidying as it goes. The clean code must pass every test, old and new, and fixed code quality checks: static analysis of the back end, and formatting then linting of the front end. Their rules are held by OfficeBuild's tools, never by the application, so the AI can not change them, and a rule turned off in the code is itself a problem. They change only with a release of OfficeBuild, reaching people with OfficeAssistant's image, never loaded from elsewhere. Formatting is applied, not checked, so no try is spent on spaces. How much of the change the tests run is measured too. Only the release branch reaches `main`, so the churn stays on the change's branch and never reaches `main`.
3. **Security.** The AI assesses the code and the running application, as a penetration test would, and fixes what it finds, in one pass. Then tools that are not AI look for more. Only findings at or above a set severity get one more turn of the AI, so the run never loops looking for the next issue. See [Security in one pass](#security-in-one-pass).

Each stage answers a fixed status, so OfficeAssistant knows the outcome without reading the AI's words.
A stage that fails is tried again, up to three times in all.
If it still fails, the run stops and OfficeAssistant goes back to prototyping, with the prototype as it was.
The person sees a plain reason, worded by OfficeAssistant from the stage's status, and the AI explains what it found.

The code that results is the release candidate.

### Quality from structure

The person is rarely technical, so can not judge the code. So a release's quality depends as little as it can on the AI judging its own work.

* **Components over the AI's own code.** The AI builds from OfficeCloud's components, made and tested by skilled people, rather than writing its own, such as sign in. So there is less for the AI to get wrong.
* **OfficeAssistant judges each stage,** from Git, the files it knows and tools that are not AI, never from the AI's words. Each check answers a fixed status.
* **Measures, not opinions.** Whether the tests test the change, the code quality checks and the coverage are measured by tools, the same every time.
* **The AI is trusted only where no tool can judge,** such as a security finding it says it fixed, or that a change only alters how the application looks. Ideally it adds a test for each fix, though that is not always possible.

Coverage is measured for the lines the change adds or changes, for the back end and the front end each. At first it is only recorded in the change's folder and shown, never failing a stage, until enough releases show what a reasonable figure is. A figure may then be set in OfficeBootstrap's configuration.

Measures of clean code itself, beyond these checks, are being researched in `~/placement-choice-study`. Once there are tools, `check` runs them and gives what they find to the AI, as it does the other checks.

### Security in one pass

Security could loop without end: each fix, and each new look, may find another issue, each costing more of the AI. A small business's application does not need that. So:

1. **One pass, with an attack.** The AI attacks the running application, as a person trying to break in would, on this computer only, where the seed data loads afresh on each start. Every endpoint of the API is tried signed out, as a seed user of each role, including one without the endpoint's role, and as one user reaching another's data, with malformed, oversized and injected input. The pages are tried for script injection. The AI also reads the code. It fixes what it finds, and writes `security.json`: each attack, who it was tried as and its outcome, and each finding with a severity, `critical`, `high`, `medium` or `low`, and whether it is fixed. Each fix names a black box test repeating its attack, so the hole can not quietly open again. An endpoint not attacked signed out and as each role fails the stage as `not_attacked`. Each request the application answers is recorded, so the attack is proven made, not only reported.
2. **Tools look for more.** `check` runs security tools that are not AI: secrets left in the code, and static security rules. Their findings are added to the AI's.
3. **One follow up, only if needed.** The findings not fixed at or above the severity set in OfficeBootstrap's configuration, `high` at first, get one more turn of the AI, naming only them. It is not asked to look again.
4. **The rest are kept.** Findings below that severity are kept in the change's folder, for a later change, and the stage still passes. A finding at or above it, still not fixed after the follow up, fails the stage as `not_fixed`.

Known flaws in what the application depends on, CVEs, are not the person's to deal with. They are too much for a small business owner. The application is built from OfficeFloor's components and the platform's pinned versions, such as TanStack's, so OfficeFloor checks its own releases for known flaws, and fixes them in security releases. The person gets the fixes by upgrading, as `check_upgrades` offers.

### Pausing

Some failures are not the change's: the AI is signed out, `signed_out`, its account can not pay, `billing`, or its provider is too busy, `busy`. Trying again at once can not help, and going back would throw away the stages already done, so the person would pay for them again. So the run pauses.

* The work so far is kept: the stages passed, and the stage under way as the AI left it. The try is not counted.
* The page says plainly what to do: sign in again, check the account with the provider, or wait a moment. Then the person presses **Carry on**. While signed out, Carry on is greyed until they sign in.
* Carry on asks for the same stage again, telling the AI to carry on from what is there.
* A pause outlives OfficeAssistant, as the stage reached is read from Git. After a restart the page offers Carry on.

When the provider is busy, the run first waits a minute and tries again by itself, the progress bar saying it is waiting. Only if it is still busy does the run pause, saying the AI is busy, and asking the person to press Carry on again in a moment, when it may be less busy.

Any other reason a turn fails, such as `too_many_steps`, counts as a try.

### Cancelling

The person can cancel the run at any time, while it runs or is paused. The page first says the release will have to start again from the beginning, using the AI again for every stage. Once they confirm, the AI's turn is ended, and OfficeAssistant goes back to prototyping with the prototype as it was, as when a stage fails.

## Final review

The release candidate is built and started, with its seed data, and its window opens for the person to try it a last time.
The choice to go live is on OfficeAssistant's page.

* **It works.** The person presses the button saying the application looks good to go live, and it goes live.
* **Something is not right.** The person asks for a fix. The fix is made to the release candidate, every test runs again, and the security check runs for what changed. A few small fixes are expected.
* **Too much is not right.** The release run stops, and OfficeAssistant goes back to prototyping, so the change is got right before releasing again. The release candidate's code becomes the prototype's starting point, so nothing is lost.

Too much is decided by a fixed limit on how many lines the fixes change in all, never by the AI's judgement, and never by how many rounds there are.
The limit guards the clean code from churn and erosion, not correctness, which the tests check.
Small tweaks, such as colours, wording and placement, change few lines, so many of them still go live. Final review mostly tweaks how the application looks, which is not a reason to start again.
The limit is set in OfficeBootstrap's configuration and given to OfficeAssistant, so it can be tuned for everyone without a release of either. Settings that override it may come later.

## Going live

The first time, the person makes two choices, then they are set up:

1. **Where the application runs.** AWS first. Azure may be offered later. The person's account is set up, with the AI's help if they have none. The AI suggests the Region nearest the person's customers, and the person confirms it.
2. **Where the code is kept,** always as a private repository:
   * **The cloud's own store,** such as AWS CodeCommit. It is set up by itself, in the person's own account, with no other service needed.
   * **GitHub or GitLab.** The AI helps the person set it up.

Then:

1. The release branch is merged to `main`, and pushed to where the code is kept. Before the first push, the commits' email becomes the person's, as in [Who made each change](#who-made-each-change).
2. The change's history is kept in the application, for later review. This is why spoken prompts are turned into text first. See [The change's history](#the-changes-history).
3. The application is built from `main` and deployed to AWS. No AI takes part: OfficeCloud's components describe their own CloudFormation, so the deployment is fixed.
4. The person is told the application's public address, at first a CloudFront address.

A domain name of the person's own comes later.

## Running costs

Looking after an application means knowing what it costs to run, as well as how it is used.
Usage says what to improve. Costs say what that improvement will cost, and when the application is outgrowing what is free.
So once an application is live, its costs are fed back like its usage: to the person, plainly, and to the AI, in how it designs each change.

* **Where the costs come from.** The person's own AWS account, read only. Each application's resources carry a tag naming it, so its costs are told apart from anything else in the account. Costs come from Cost Explorer, which AWS fills in about once a day, and the use of each free allowance from AWS's Free Tier usage, with AWS's forecast for the month. Each request to Cost Explorer costs a cent, so they are read at most once a day and kept, which costs cents a month.
* **The dashboard.** Very simple, in plain words, one card for the application: what it has cost this month so far, what AWS expects the month to cost, and a small bar for each recent month. Beneath it, each free allowance the application uses, such as Lambda's requests or DynamoDB's storage, as how much of it is used. Nothing on it changes anything.
* **A warning before a bill.** At going live, an AWS Budget is set up for the application, at an amount the person confirms, so AWS emails them before it is passed, even while OfficeAssistant is closed. Two budgets cost nothing.
* **For the AI.** OfficeBuild's MCP server gives the costs and the free allowances with a `costs` tool, as `usage` gives the usage, so the AI weighs them in its design. Before adding a component or changing how data is kept, it says what the change may cost to run, and chooses what stays free where it can. Its statuses are fixed, such as `no_account` before going live.
* **Trends.** Once there are a few months of costs, the trend of each free allowance says when it will be passed at the rate it is growing. OfficeAssistant tells the person ahead of time, in plain words: which part is growing, about when it stops being free, and roughly what it will then cost.
* **Growing the application.** Passing the free allowances means the business is growing. At that size it can afford help, and it is where real technical expertise is needed: choosing between designs that cost differently, such as moving from Lambda to containers, or caching. So the heads up also offers a call with a person who can help, booked through OfficeHQ, rather than leaving the AI to decide alone.

Costs are known only once the application runs on AWS. While prototyping there is no cost, as it runs on AWS Emulator, so the AI says only what a change may cost from the services it uses, as each component lists them.

## The change's history

Each change keeps its whole history, in a folder named by when the change started, such as `changes/2026-12-04T10-15-00Z/`.
It is committed with the change, so it reaches `main` and the code's repository with the code.

* **The questions,** `questions.json`, as downloaded when the change started.
* **The requirements,** `requirements.json`, with each answer and who gave it. See [Requirements](#requirements).
* **One JSON file for each prompt,** numbered in order, such as `0001.json`. It holds the format's version, `version`, when the prompt was given, `given`, who gave it, `by` with their name and login, the prompt as text, `prompt`, and the AI's response as the page showed it, `response`. Only prompts while prototyping are kept, once the AI's turn is done. Each is committed with what the AI changed for it, and with the usage of what was tried before it. A turn that fails keeps nothing, as the person sends the prompt again, and what it changed is committed with the next prompt.
* **The usage of each prompt's change,** beside it, such as `0001.usage.jsonl`: one line for each thing the person did while trying that change. See [Usage metrics](#usage-metrics).
* **A release file,** `release.json`, written at the release run. It holds the format's version and the AI's summary of the change. It is kept for the history only. That the change was released, and when, is known from its folder reaching `main`.
* **A security report,** `security.json`, written at the release run. It holds the format's version and each finding, with what it was, where, and whether it is fixed.

The version lets the format change later while older history can still be read.

## The page

The page stays very simple, as the person is rarely technical. The fewer buttons the better.

It is one column, read down like a document, so the conversation and what the person does next never look apart.

* **First** comes the conversation, and what is happening. It is the focus. As in a messaging app, the AI's bubbles are on the left and the person's on the right, in another shade. An answered question stays, with the person's answer under it. Read aloud, the page follows the words down.
* **Beneath** is one bar for what the person does next: the prompt box, with one big button to its right, and below it the release button.

The big button is Speak while the box is empty, and Send once something is typed, so the person never chooses between two buttons.
Pressing Speak makes it Send, where the pointer already is. A Cancel button as big shows to its left while the person is speaking. It throws away what was said, sending nothing, so they can start again.
When the AI asks with options, the box and the big button still take the person's own answer, typed or spoken.

While prototyping, the release button is always shown below the prompt box, so the person knows it is there.
It can be pressed only when the last change has built, the application is running, and the AI is not working. At other times it is greyed.
Once pressed, the prompt box, Speak and Send are greyed until the release ends, while its progress bars show each stage, so nothing is asked of the AI mid release.
Cancel shows below the progress bar, and Carry on beside it while the run is paused, as in [The release run](#the-release-run).

There is always something on the right prompting the person to act, or a progress bar saying what is happening.

## Testing this flow

* **With the mock AI, in CI.** OfficeBootstrap's end to end tests take the mock through every state. The mock writes the files, so every fixed step and every state change is proven on each push. The project's folder is on the computer, so the tests check its Git history there, such as each change's branch and who made each commit.
* **Where the code is kept, in CI.** A bare repository in the test's own folder stands in for it, reached by `file://`. It needs no service and no secrets, and proves pushing, branches and the email rewritten before the first push.
* **With a real AI, by hand.** OfficeBootstrap's `verify.sh` checks each AI image meets the AI interface. A second level, still to write, takes a real AI through this whole flow with one very clear request, to show it builds the application and makes it ready to release. It pushes to a real private repository on GitHub and on CodeCommit, which need real accounts.

## Status

Planned. The AI interface, OfficeBuild's `build`, `check` and `deploy` tools, and voice prompts turned into text exist. The rest is to build.

Done so far, on 4 December 2026:

* The front end's MCP server, `officecloud-vite-mcp`, in OfficeCloud's `frontend/vite-plugin`, keeping the agreement `officecloud_build` and `officecloud_test`, using pnpm.
* The template, [OfficeTemplate](https://github.com/officefloor/OfficeTemplate): one endpoint, one TanStack page, black box tests with their own data, `seed`, `changes` and `AGENTS.md`. OfficeBuild's `check` passes on it, and `officebuild:assemble` makes its deployment. Not yet released.
* pnpm replaces npm in every repository.
* The npm organisation `@officefloor` exists, owned by the release coordinator.

Done on 5 December 2026:

* The Vite plugin is `@officefloor/officecloud-vite`, and the template names it by version, as it will once published, never by a `file:` path. Until then it comes from a local registry, as Maven's components come from `~/.m2/repository`. OfficeCloud's `frontend/vite-plugin/install-local.sh` tests it and publishes it to Verdaccio, in the container `officeassistant-registry` on `127.0.0.1:4873`, starting it when not running. OfficeBootstrap's local configuration starts the same registry, on its network. pnpm on this computer finds it through `~/.config/pnpm/config.yaml`, which also lets through a package published in the last day, as pnpm 12 refuses one otherwise. So `package.json` is the same locally and when published.
* Usage metrics, decided in OfficeCloud's `docs/decisions.md`. The Vite plugin adds `alive.js` to every built page, sending pages, actions, load times and errors to `POST /api/alive`. `UsageEndpoint` in `officecloud_lambda` writes each as a line of JSON to standard output, so on Lambda to the function's log group, kept 30 days. The template links the endpoint, its test checks the page sends and the back end takes it, and `AGENTS.md` tells the AI to name each action with `data-action`. Locally the lines go to the console. Still to check on AWS: the lines in the log group and a Logs Insights query over them.
* The template is packaged as one zip, `net.officefloor.build:template:<version>:zip`, by OfficeTemplate's `release/pom.xml`, holding every file Git tracks apart from `release/`, `.github/`, `build-local.sh` and `test-local.sh`. `mvn -f release/pom.xml install` puts it in `~/.m2/repository`. The platform BOM names its version, and OfficeBuild's `Template` holds its coordinates and the one Maven command that unpacks it, needing no project. An application unpacked from it builds and passes its tests. Its release job, `.github/workflows/release.yml`, is written, and first runs in step 14.
* OfficeAssistant's image holds Node 22, checked against nodejs.org, pnpm 12 with its native binary, and `officecloud-vite-mcp`, unpacked from the Vite plugin at the version the platform names, which OfficeBuild's `Template` gives. `build-image.sh` takes the plugin from the local registry, checked against its integrity, and the image workflow packs it from OfficeCloud until it is published. Nothing is fetched while building. Locally, OfficeBootstrap gives the container `pnpm_config_registry`, the local registry by its name, which passes every other package on to npm, and `pnpm_config_minimum_release_age_exclude`, as pnpm 12 reads `pnpm_config_` variables though not `npm_config_` ones. The template's front end installs and builds inside the image. OfficeBootstrap's `./e2e/run.sh`, with the local image, mounts `~/.m2/repository` and joins the local registry to its network, checking OfficeAssistant finds the plugin there, and passes.

Done on 5 December 2026, step 5:

* Seeding, in OfficeBuild's `Seeding`. It unpacks the template with Maven in a folder of its own, beside the project, writes in the platform's version as `officebuild-version` and the project's name as `<application>`, then moves it into place, so a half seeded project is never seen. Renaming changes the folder and `<application>`. Each answers a fixed status, such as `seeded`, `name_not_valid`, `already_exists`, `unpack_failed` or `plugin_not_matching`.
* The Vite plugin's version is never written in. A front end builds with its lock file frozen, and the lock file holds the plugin with its integrity, so the template must already name the platform's version. Seeding refuses one that does not. OfficeBuild's `PlatformTemplateTest` seeds the real template the platform names and checks its `package.json` and lock file both name the platform's plugin, so a platform naming a template that disagrees can not be released.
* OfficeAssistant seeds the first project, `my-application`, when its page first opens, with a progress bar. `GET /api/projects` gives the projects, the one worked on, and a state, `ready`, `seeding` or `failed` with its reason. `POST /api/projects` starts a new one the person names, and `POST /api/projects/active` chooses another. The one worked on is kept in the person's settings. `Projects.rename` renames one, with nothing yet calling it.
* OfficeAssistant starts OfficeBuild's MCP server itself, in the project worked on, and starts it again when that changes. Each conversation with the AI names that project. `OfficeAI_Claude` and `OfficeAI_Gemini` work in any project named, no longer only `default`, and the mock's `/write` writes into the newest session's project.
* OfficeBootstrap's `./e2e/run.sh` proves the first project is seeded from the template in `~/.m2/repository`, then builds in it.

Done on 5 December 2026, step 6:

* OfficeBootstrap gives OfficeAssistant who is running it, their login and full name, and the address of the questions, `site/questions.json`, published beside the configuration. Locally, the file in the repository.
* Each project is a Git repository. The template is committed on `main`, then each change starts on its own branch, `change/<when it started>`, with its questions and their guidance in the marked section of `AGENTS.md`. `Change` gives the state from Git: new, gathering, prototyping or released. Commits are made under the person, with the AI in the email, `<login>-<ai>@officefloor`.
* Once the AI writes a complete `requirements.json`, OfficeAssistant adds who gave the answers, commits it, renames a new project from its answer, and the page starts a new conversation for building, still showing what was said. After a release, the next prompt starts a change, with the lighter questions, carried into its new conversation.
* The page is one column: the conversation, in bubbles as a messaging app, then one bar of the prompt box and a big button that is Speak while the box is empty and Send otherwise, with Cancel while speaking, and the release button greyed while prototyping.
* OfficeBootstrap's end to end test proves the whole flow with the mock AI.

## Building it

In this order. Each step is proven before the next starts.

Nothing is published until step 14. Every step builds and tests on this computer: Maven components from `~/.m2/repository`, npm packages from the local registry, and images tagged `:local`. A release on Maven Central can never be deleted, so publishing once, after everything passes locally, avoids releasing a version that proves wrong. Until then the local tests are the gate, as GitHub's CI cannot see what is built only on this computer.

1. **The Vite plugin from a local registry.** Done, see Done so far.
2. **Usage metrics in OfficeCloud.** Done, see Done so far.
3. **Package the template.** Done, see Done so far.
4. **OfficeAssistant's image.** Done, see Done so far.
5. **Seeding.** Done, see Done so far. What starts the rename once requirements are gathered is part of step 6, with the New state.
6. **States from Git status.** Done, see Done so far.
7. **The application's window,** as in [The application's window](#the-applications-window). In this order:
    1. **This plan,** written here. The usage files are keyed by prompt number from the start. Until step 8 writes the prompt files, every line goes to the first change's `0000`, or to the released change's last prompt, and step 8's test checks it moves on to `0001`.
    2. **Tried first,** by hand in OfficeAssistant's image, on 5 December 2026, with AWS Emulator 1.0.1046. Each worked: the emulator installed and started as the container's user; the template assembled, and its main stack deployed without its hosting in under 3 seconds, making the function's log group and role; a JVM in the container writing a usage line to that log group through `AWS_ENDPOINT_URL`, while still trusting other sites; Logs Insights over usage lines, including `filter prompt = "0002"`, with `filter ispresent(<field>)` before grouping, as a group is otherwise also made for lines without the field; and the window's place and size kept across closing and opening, once the xpra client runs through XWayland.
    3. **OfficeBootstrap** starts the xpra client through XWayland on Linux, so the window opens again in place. Done: the display's `attach` is given for each system, with `--env=GDK_BACKEND=x11` on Linux.
    4. **OfficeCloud:** how each part loads its seed data after deploying, and the key value store's loader. Lambda hosting and the front end mark their hosting resources as left out when run locally. Done: each resource left out has `Local` false in its definition, and each stack lists them as `NotRunLocally` in the manifest. The front door and the front end are wholly left out, so the stacks of `us-east-1` are too. Seeds are data, `Seeds` in the definition and manifest, loaded by each module's `SeedType`. The key value store loads `seed/store/<table>.json`. See Running locally in open question 44 of OfficeCloud's `docs/decisions.md`.
    5. **OfficeBuild:** the deployer's emulator mode, the `run` tool with its fixed statuses, the usage lines to the log group and to the usage file of the prompt being tried, each naming its change and prompt, and the MCP server's `usage` tool. Its tests start the emulator in Docker, as its others do. Done: the goal `officebuild:run` does it, so a developer runs the same way, and the MCP tools `run`, `stop` and `usage` use it and `officebuild:usage`. `run` takes the change, the prompt tried and the prompt the change started from. Each status is one line Maven writes, and `run` answers `build_failed` too. The function runs in a JVM of its own, with a runner using only the JDK. See Running locally in OfficeBuild's `docs/design.md`.
    6. **OfficeAssistant:** the emulator in its image, starting and stopping the application around each turn, `GET /api/application`, the window, and the page's progress bar and plain messages while it starts. Done: `Application` runs it through the MCP server's `run` and `stop`, and `stop` now answers at once, even mid build, so the application stops the moment a prompt is sent. The installed emulator starts apart from what started it, so stopping a run never stops it. Tried in the image with the template: the first start took 37 seconds, building included, and the next 21, with the emulator kept. The window opened on the application's own page, trusting its certificate, and opened again with the size and place it closed with. Moving it needs an xpra client, so moving and opening again in place was tried by hand in part 2.
       Before it, one way to run: OfficeCloud's `AwsEmulator` starts the emulator for its tests and for OfficeBuild, installed or in Docker, and keeps it running, as the tests already kept it. OfficeBuild's new `officebuild_run` is the one way an application runs locally: `officebuild:run`, the JUnit extension `LocalRunExtension` for the black box tests, and `RunLocally` from an IDE, with a debugger if wanted. Each build describes what to run, so none repeats the pom. Each run removes what the application deployed before and deploys it again, and restarts the emulator clean should that fail. Stopping the application leaves the emulator running, so a run again takes about 2 seconds of the emulator's time rather than about 9. So a developer with an IDE works as OfficeAssistant does with the AI, and an application can be handed to a team as it grows. Done. So in the image the emulator starts once, and only the application stops and starts around each turn.
    7. **OfficeTemplate:** `run-local` uses OfficeBuild's `run`, so a developer runs it the same way. Its black box test uses `LocalRunExtension` with the tests' own data, in place of its own `LocalApplication`, and its build builds the front end, so one `mvn install` gives all that runs. `seed/README.md` gives the seed folders, and `AGENTS.md` tells the AI to keep the seed data up to date and to ask `usage` what the person tried. Done: a `web` module builds the front end with pnpm, through `exec-maven-plugin`, before the back end. One `mvn install` builds both and runs the 4 black box tests on AWS Emulator in about 27 seconds. `run-local` runs `officebuild:run`, and an IDE runs `RunLocally`. The template's lock file names the Vite plugin that leaves the front end out when run locally. Trying it found an emulator's process identifier left after it ended, which made an emulator in Docker look installed. So OfficeCloud's `AwsEmulator` now trusts an identifier only while it names a running emulator, and a start first stops whatever an earlier one left.
    8. **End to end.** The build test changes the template's own application, as it is runnable, in place of writing a plain Maven project over it. It checks the application starts after a turn, answers inside the container, its window opens and closes, a usage line reaches the log group and the usage file of the prompt being tried, naming it, and the mock's `usage` call answers it. A usage line made before the first prompt of the next change belongs to the released change's last prompt. Done: the build test passes with the native OfficeBootstrap, the mock AI and the template's application. Getting there made these changes:
       * The image installs Apache's Maven 3.9.16, as the template's build needs Maven 3.9, and Debian's is 3.8.
       * It installs the browser of the Playwright that OfficeBuild names, which the template's tests are checked to name, so a test never downloads it.
       * OfficeBuild's `run` starts and stops the application under one lock, and a stop waits for what it started to end, so a rename and the end of a turn never start it twice.
       * A stopped run keeps describing itself, so `usage` asks the emulator's log group while the application is stopped and changed.
       * OfficeAssistant writes why a run failed to its container's log.
       * In CI, the end to end test takes OfficeBuild, OfficeCloud and the template, unpublished, from one Maven repository, and the Vite plugin from the local registry.
8. **The prototyping loop,** committing each prompt's change and writing its history in `changes`. Done: each prompt is kept as in [The change's history](#the-changes-history), and the application tries the last prompt kept. Renaming a project is committed by itself, so the first prompt holds only its own change. The application's window is closed through the display's window manager, as a person closes it, so the page sends the last of what the person did before the application stops. The end to end test checks each prompt's commit and file, and that the usage of the prompt just tried is found.
9. **The component catalogue,** as in The component catalogue in OfficeBuild's `docs/design.md`, so the AI builds applications from OfficeCloud's components rather than writing its own. Today the AI is told of no component, and has no tool to add one, so an application's sign in can not use `officecloud_authentication`. Authentication is first, so sign ins use Cognito. It comes before the release run, as its tests and clean code expect an application made from components. Done, each part as below. In this order:
    1. **OfficeCloud:** each component describes itself in its jar, with `META-INF/officecloud/description.json` and `description.md`. Authentication first, then the others. OfficeCloud's Maven plugin writes the `services` while the component builds, and checks the description exists, is valid, and that the guide's examples compile, so a component can not be released without one.
       Authentication done: OfficeCloud's goal `officecloud:description` does it. The guide shows code with Doxia's snippet macro, as OfficeFloor's tutorials do, taken from the component's example application in its test sources, written as the template's `Application` is, with its API paths in `src/test/example`. The goal compiles the example as an application's build does, so the guide only shows code that compiles, and works out the `services` from what it describes. Authentication's are Amazon Cognito, Amazon DynamoDB for its sessions, AWS Systems Manager Parameter Store for its secrets, and AWS WAF for its rate rules. See item 10 of OfficeCloud's `docs/module-contract.md`. The key value store, email and storage describe themselves too, email and storage marked as optional, as S3 and SES have no lasting free allowance. Hosting, `officecloud_lambda`, describes itself too, so the AI reads how the back end runs, though every application already has it. Its services are worked out from the example put together as a deployment is, so they include CloudFront's distribution and WAF. The database and secrets stay out of the catalogue for now, as in open question 52 of OfficeCloud's `docs/decisions.md`: the database can not yet run where the person tries an application, and an application can not yet declare a secret the person gives. Checked again on AWS Emulator 1.0.1046, 6 December 2026: its DSQL still refuses JPA, and aws/aws-emulator#698 and #699 are still open.
    2. **OfficeBuild:** the goal `officebuild:catalogue`, gathering the descriptions of the components the application's BOMs name, read as files from their jars. Components built with `mvn install` are found in `~/.m2/repository` with no publishing. The MCP server's `list_components`, `describe_component` and `add_component` run it, so the AI sees what a developer sees. The listing marks each component already on the application's dependency tree, matched by its coordinates, so the AI sees hosting as already used and never adds a component twice. `check_upgrades` waits until there is a published version to upgrade from.
       Done: `officebuild:catalogue` and `officebuild:add`, and the MCP tools. Only the jars of a BOM with the property `officecloud.catalogue` are read, which OfficeCloud's BOM sets, so the AWS SDK's are never downloaded. Tried on an application seeded from the template: listing takes about 5 seconds, hosting is used, and adding sign in marks the key value store as used through it. The template's `AGENTS.md` tells the AI to use a component rather than write its own.
    3. **OfficeTemplate:** `AGENTS.md` tells the AI to look in the catalogue before writing anything a component already does, such as signing in. Done, with step 2.
    4. **OfficeCloud:** sign in's seed users, `seed/users/<user pool>.json`, loaded by `UsersSeedType`, and its guide saying so. Run locally, sign in expects the emulator's tokens, which name the emulator's own address, `127.0.0.1`, as their issuer, though the function reaches it as `localhost`. Done: tried on an application seeded from the template, where a seeded user signs in through `POST /api/auth/login` and `GET /api/auth/me` answers with their groups.
    5. **The window for the AI,** as in [The application's window](#the-applications-window). OfficeAssistant's image holds Playwright's MCP server, and the window's Chromium listens for remote debugging inside the container. OfficeBuild's MCP server passes the chosen tools through as `window.<tool>`, when started with `--window <address>`.
       Done: the image holds `@playwright/mcp` at a fixed version, and OfficeAssistant starts OfficeBuild's MCP server with `--window`, so the AI is offered only the tools chosen in [The application's window](#the-applications-window). The application now keeps running while the AI works, so the AI can see and work its window, until OfficeBuild's MCP server stops it to build. The window always opens inside the display, as clicks and menus work only there, and the display is big enough for two 4K screens side by side or one above the other.
    6. **End to end.** The mock lists the components, adds authentication with `add_component`, and writes a sign in page and a seeded user. Once the application runs, the mock signs in as that user through the window's tools, and the build test checks the page then shows them signed in, on AWS Emulator. The mock names each element by its role and name, such as `role=button[name="Sign in"]`, so its steps stay fixed.
       Done: the build test passes with the native OfficeBootstrap, the mock AI and the template's application, on 7 December 2026. The mock finds sign in with `list_components`, adds it with `add_component`, and signs in as the seeded user with `window.browser_type`, `window.browser_click`, `window.browser_wait_for` and `window.browser_snapshot`. The window stays open after, as nothing changed. See OfficeBootstrap's `e2e/README.md`.
10. **The release run,** as in [The release run](#the-release-run): tests, clean code, then security, each with fixed statuses and three tries. The release button can then be pressed, and the prompt box, Speak and Send are greyed while it runs. The first release's choices, AWS, the Region and where the code is kept, are made in step 11, as only going live needs them. In this order:
    1. **This plan,** written here. The run is OfficeAssistant's, not the AI's. OfficeAssistant asks for each stage with a fixed instruction, then judges the stage itself, from Git, from files it knows and from OfficeBuild's `check`, never from the AI's words.
       * **Only the release reaches `main`.** All the churn of prototyping stays on the change's branch, which is never merged. The release makes `release/<change>`, such as `release/2026-12-05T10-15-00Z`, from where the change's branch left `main`, holding only the clean change. So `main` gets the release's commits, never the prototype's.
       * **Tests,** on the change's branch, as they must pass against the prototype the person is happy with. The AI is asked to write the tests. The stage passes when the change adds or changes a file in `tests`, and `check` passes. Its statuses are `passed`, `no_tests` and `check_failed`.
       * **Clean code,** on the release branch. OfficeAssistant makes it from where the change left `main`, then copies in `tests`, `seed` and the change's folder as the tests stage left them, so the prompts and their usage are kept. It writes the prototype's whole change, as one diff from the code before it, to `.release/prototype.diff`, which Git ignores. The AI is asked to make the change again from it, and to write `changes/<change>/release.json` with its summary of the change. The stage passes when `tests` is as the tests stage left it, `release.json` is valid, and `check` passes. So a test is never weakened to pass. Its statuses are `passed`, `tests_changed`, `no_summary` and `check_failed`.
       * **Security,** on the release branch. The AI is asked to assess the code and the running application, fix what it finds, and write `changes/<change>/security.json`: the format's version, and each finding with what it was, where, and whether it is fixed. The stage passes when every finding is fixed, no test the earlier stages left is changed or removed, and `check` passes. The AI may add tests for what it fixed. Its statuses are `passed`, `no_report`, `not_fixed`, `tests_changed` and `check_failed`.
       * **Known from Git.** Each stage that passes is committed by itself, under the person with the AI in the email, as each prompt is, with a trailer naming the stage, such as `Release-Stage: tests`. The trailer is OfficeAssistant's own, never the AI's. So the Releasing state, and the stage reached, are read from Git: the change's branch ending in the tests stage's commit, or a release branch. A restart carries on at that stage, with its tries afresh.
       * **Three tries.** A stage that fails is asked again, its instruction naming the status, up to three tries in all. A turn ending in `error` counts as a try, apart from `signed_out` and `billing`, which stop the run at once, as trying again can not help. Step 7 changes this: they and `busy` pause the run instead.
       * **Going back.** When a stage still fails, OfficeAssistant removes the release branch and the tests stage's commit, so the prototype is as it was, starts the application again, and shows a plain reason, worded from the stage and its status. The AI's last message follows, saying what it found.
       * **The run outlives the page.** It runs in OfficeAssistant, in an AI session of its own, which a page closing or reloading never ends. `POST /api/release` starts it. `GET /api/release` gives the stage, the try, and the outcome with its status, which the page shows as one progress bar that keeps moving.
       * **Where it ends.** The release branch with both its stages committed is the release candidate. Going live, in step 11, merges it to `main`, and then removes the change's branch, as its prompts are kept in the change's folder. Until step 11, the page says the change is ready, and going live is still to come.
    2. **OfficeBuild:** `check` answers a fixed status, `checked` or `check_failed`, as `run` does, so OfficeAssistant judges a stage without reading its message. Done: a component that does not build or pass its tests, the back end failing, and a component's MCP server not starting each answer `check_failed`.
    3. **OfficeTemplate:** `AGENTS.md`'s At the release names each stage's instruction, what passes it, and the formats of `release.json` and `security.json`. `.gitignore` names `.release/`.
       Done: each stage says which branch it is on, what to do, what passes it and the statuses it fails with. `release.json` holds `version` and `summary`, and `security.json` holds `version` and `findings`, each with `issue`, `where` and `fixed`, empty when none is found. `changes/README.md` names every file of a change's folder.
    4. **OfficeAssistant:** the release branch, the Releasing state, the three stages and their checks, the tries, going back, `POST` and `GET /api/release`, and the page: the release button, the greyed prompt box, Speak and Send, the progress bar, and the reason on going back. Its tests make a project with Git, with stand ins for the AI and for `check`.
       Done: `Release` runs the stages on a thread of its own, through `ReleaseAi`, an AI session of its own, and OfficeBuild's `check` through the MCP server. Before the tests stage, anything not committed, such as the usage of the last prompt, is committed by itself, so going back leaves what was tried as it was. The prototype's diff leaves out `changes`, `tests` and `seed`, as the release branch takes them from the change's branch. A later try of the clean code stage puts back only `tests`, so the AI's work is kept. `.release/` is also ignored in the project's own Git settings, for a project seeded before the template ignored it. A question the AI asks while releasing is answered for the person, telling it to decide, as the person is not asked. `signed_out` and `billing` go back at once, so the person signs in or checks their account, then presses Release again. No other project can be chosen or started while releasing, as OfficeBuild's MCP server stays in the one released. `ReleaseTest` proves each stage passing, failing each of its ways, an error counting as a try, and carrying on from the stage Git says was reached.
    5. **The mock AI:** its rules match each stage's instruction, so a test scripts a stage passing, failing its check, or ending in `error`. Checked first, as its rules may already do it.
       Done, with no change to the mock: its rules already do it. Each instruction names its stage, `the tests stage`, `the clean code stage` or `the security stage`, so a rule matches one alone. The test knows the change, so it writes `changes/<change>/release.json` and `security.json` itself, as it already writes `requirements.json`. A try after one failed ends with `The last try failed: <status>`, so a `regex` rule answers it differently. The mock's tests prove each instruction, as `Release` words it, matches only its stage's rule, and its README says how to script a stage.
    6. **This plan for quality from structure,** written here on 7 December 2026, in [The release run](#the-release-run): the size warning, tests that fail without the change, code quality checks, coverage, security in one pass, pausing and cancelling. Done.
    7. **OfficeAssistant: pausing and cancelling.** `signed_out`, `billing` and `busy` pause the run, keeping its work and not counting the try, in place of going back at once. `busy` first waits a minute and tries once more by itself. Carry on asks for the stage again, telling the AI to carry on from what is there. Cancelling ends the AI's turn and goes back. `GET /api/release` gives the outcome `paused` with its status. The page shows the plain message, Carry on, greyed while signed out, and Cancel with its warning. `ReleaseTest` proves pausing in each stage, `busy` passing on its own try or pausing, carrying on from the work kept, a restart offering Carry on, and cancelling while running and while paused.
       Done: a pause is kept in `.release/paused.json`, which Git ignores, naming the stage, the try, why the try before it failed, and the AI's reason. So a pause outlives OfficeAssistant, and while writing the tests, which Git shows nothing of, it still reads as Releasing. `POST /api/release` carries on, asking the same try again with the instruction ending `This try stopped part way, so carry on from what is already there.` `DELETE /api/release` cancels: a run under way has its AI session ended, and a paused one goes back at once. `GET /api/release` gives the outcomes `paused`, `cancelling` and `cancelled`. While `busy` is waited for, the status is `busy`. No other project can be chosen while paused, as while running. The application is not started while paused, as the project may be on its release branch. Carry on needs no greying of its own, as the page shows the sign in panel in place of the conversation while the AI is signed out.
    8. **Tests that test the change.** OfficeBuild's `check` is given the commit the change started from, and runs the change's tests and seed data against that commit's code, in a folder of its own, answering a fixed status. OfficeAssistant's tests stage fails with `not_testing_change` when they all pass there. OfficeBuild's tests prove a test of something new fails there, and a test of what was already there passes. A change with no new test passes when `changes/<change>/tests.json` gives a fixed reason, `looks_only` or `configuration_only`, and `check` passes. Without either, it fails as `no_tests`, as now. The template's `AGENTS.md` gives the format, and final review shows that no test was added.
       Done: OfficeBuild's `check` takes `before`, a commit, and answers `checked`, `check_failed` or `not_checked`, from a Git worktree of that commit with `tests` as the project has them now. See OfficeBuild's `docs/design.md`. OfficeAssistant checks against where the change left `main`, once `check` passes, and fails the stage as `not_testing_change` when every test passes there. `not_checked`, when the tests could not be run there, fails the stage too. A release must leave tests that run, as no one fixes them later. So it is a try, and after the last try the change goes back to prototyping. The tests stage's instruction now says at least one test must fail without the change, and names `tests.json`. Showing that no test was added waits for final review, in step 11, as there is no final review yet. `CheckBeforeTest` in OfficeBuild proves a test of something new fails there, a test of what was already there passes, a test removed from the change is left out, and the project is left as it was. `ReleaseTest` proves going back as `not_testing_change`, releasing a change needing no new test, and going back as `not_checked` when the tests can not be run against the earlier code.
    9. **Code quality checks.** The template holds the rules for formatting, linting and static analysis of the back end and the front end, and OfficeBuild's `check` runs them, answering `check_failed` and saying what failed, so the AI can fix it. `build` does not run them, so prototyping stays quick. The tools are in OfficeAssistant's image at fixed versions, with Apache compatible licences. OfficeAssistant's clean code stage fails with `rules_changed` when a rule's file differs from `main`. The template's `AGENTS.md` says so.
       Done, with the rules held by OfficeBuild's tools rather than the template, as decided on 7 December 2026, so there is nothing in the application for the AI to change and no `rules_changed`. OfficeBuild's new module `officebuild_quality` holds both checkers. The back end is checked with PMD, its rules finding likely faults and code too complex to follow, never matters of taste. The front end is formatted with Prettier, then checked with ESLint, with typescript-eslint and the rules of React hooks. A rule turned off in the code, by `@SuppressWarnings`, `NOPMD`, an `eslint-disable` comment or a `@ts-` comment, is itself a problem. The goal `officebuild:quality` runs both, so a developer checks as OfficeAssistant does. `check` runs it once the tests pass, answering `quality_failed` with each problem's file, line and rule, and takes `quality` false to leave it out. The tests stage leaves it out, as the prototype's code is made clean in the next stage. The clean code and security stages fail as `quality_failed`. OfficeAssistant's image installs the front end's checker from OfficeBuild's jar, so nothing is fetched while checking, and names it in `OFFICEBUILD_QUALITY_WEB`. Java formatting is left out, as no formatter for the tab style has an Apache licence. The black box tests in `tests` are not checked, as the person's application is the code that must be kept well. The template's code passes as it is.
    10. **Coverage.** OfficeBuild's `check` measures how much of the lines changed since a commit the tests run, for the back end and the front end each, and answers the figures. OfficeAssistant records them in `changes/<change>/quality.json`, and final review shows them. No stage fails on them yet. The figure to require, if any, is decided once enough releases are seen.
       Done. `check` takes `since`, a commit, and answers `coverage`: of the lines holding code that the change adds or changes, how many the tests ran, for the back end and the front end each. Lines changed are found with Git, committed or not. The back end is measured with JaCoCo's agent in the function's JVM, EPL 2.0, which Maven downloads like any dependency and which never ships in the application. The front end is measured by Chromium around each page, through the template's Playwright fixture `tests/fixtures.ts`, and led back to the lines of `web/src` by the build's source maps, which Vite writes only when measuring. A changed line the tests never load counts as not run. Code Vite leaves out of the build, as nothing uses it, is not counted. `officebuild:coverage` works the figures out, so a developer measures as OfficeAssistant does. The clean code and security stages measure since where the change left `main`, and record the last figures in `quality.json`, with `measured` or `not_measured`. Final review is to show them, in step 11. A test importing from `@playwright/test` rather than the fixture is not measured, so the template's `AGENTS.md` says to import from the fixture.
    11. **Security in one pass, with an attack.** The AI attacks the running application, on this computer only, where the seed data loads afresh on each start. Every endpoint in `officefloor/rest` is tried signed out, as a seed user of each role, including one without the endpoint's role, and as one user reaching another's data, with malformed, oversized and injected input. The front end's pages are tried for script injection. `security.json` lists each attack: the endpoint, who it was tried as, `signed_out` or a seed user, what was tried, and its outcome, `refused`, `allowed` or `issue`. It gives each finding a severity, and each finding fixed names the black box test in `tests` that repeats its attack. OfficeAssistant reads the endpoints from the API's YAML and the users from `seed/users`, and fails the stage as `not_attacked` when an endpoint was not tried signed out and as each role, and as `no_test` when a fix names no test there. OfficeBuild's `check` runs the security tools, for secrets and static security rules, in OfficeAssistant's image at fixed versions, and answers their findings with the same severities. Known flaws in dependencies are OfficeFloor's, checked in its own releases, as in step 14. OfficeAssistant gives the AI one follow up turn naming only the findings not fixed at or above the severity set, keeps the rest in the change's folder, and fails the stage as `not_fixed` when one is still not fixed. The template's `AGENTS.md` gives the attack, the format, and says the AI is not to look again in the follow up.
       Done. The security stage's instruction and the template's `AGENTS.md` give the attack. OfficeAssistant lists the endpoints from each module's `src/main/resources/officefloor/rest`, and the roles from the groups of the users in `seed/users`. With no seed users, signed out is enough. A fix's test must be a file in `tests`. The follow up is once a try, and a turn that pauses in it pauses the stage as any turn does. A finding of unknown severity is taken as severe. `check` runs the secret scan with the quality, answering each finding's severity, and the static security rules are part of the quality's rules, now also keeping the front end from setting HTML or `javascript:` addresses. The tools' findings below `high` are kept in `security-found.json`. Security tools that could not run fail the stage as `check_failed`, as secrets left unchecked are not released. The seed data and `tests/data` are left out of the secret scan, as they are never deployed.
    12. **Proof of the attack.** OfficeBuild's local run records each request the application answers: its method, its path as the API names it, its status, and the signed in user's name and groups, never a body, a header's value or a password. OfficeAssistant checks the requests the attack reports were made, failing the stage as `not_attacked` when one was not. Done: OfficeBuild's `RequestRecorder` adds each request to the file given by `-Dofficebuild.requests`, or by the MCP server's `--requests`, naming its path from `officefloor/rest` on the function's class path. Who made a request is looked up from its session before the application answers, through where the application says its sessions are: OfficeCloud's sign in describes its sessions table and key in the manifest, as a `SessionLookup`, and reads them with `CognitoSessions.read`, which changes nothing. So nothing is added to the application for this, and every way of signing in is covered. OfficeAssistant starts OfficeBuild's MCP server with `--requests .release/requests.jsonl`, empties it as the security stage's first try starts, and removes it once the run ends, so it is not added to while prototyping. Each attack on an endpoint of the API needs a request to it, signed out or as the user it was tried as. An attack on a page is not answered by the API, so is not looked for. `ReleaseTest` proves a report with an attack not made, or made before the stage, goes back, `LocalRunTest` proves the recording through a real local run on the emulator, and OfficeCloud's `CognitoLoginTest` proves the lookup finds a signed in user without changing the session, and none once signed out.
    13. **The size warning.** OfficeAssistant measures the prototype's change as the release button is pressed, and warns of a large one in plain words before the run starts, letting the person go on.
       Done. The size is the lines the prototype adds and removes since it left `main`, counting what is not yet committed, from Git's own count, leaving out `tests`, `seed`, `changes`, `.release` and the lock files of pnpm, npm and Yarn. A file Git sees as binary has no lines. `POST /api/release` answers `large_change` with the lines and the lines warned at, set by step 14, so the run does not start. The page then says the change is large, and why that matters, with Release anyway, which sends `?large=wanted`, and Not yet. Carrying on a paused release never warns again, as it was warned of as it started. A prompt sent clears the warning, as the change is measured again when Release is next pressed. `ReleaseTest` proves what is counted and left out, a large change not starting until the person goes on, a change just under the size starting, and a large change carrying on from a pause without the warning.
    14. **OfficeBootstrap's configuration** gives OfficeAssistant the size warned at and the severity followed up, so both are tuned for everyone without a release of either.
       Done. OfficeBootstrap's configuration starts OfficeAssistant's container with `OFFICEASSISTANT_RELEASE_WARN_LINES`, 1000, and `OFFICEASSISTANT_RELEASE_FOLLOW_UP`, `high`. A change to either reaches people when the configuration is published, as OfficeBootstrap replaces a container whose arguments changed. OfficeAssistant's `ReleaseSettings` reads them, taking the default for one missing or not valid, so it always releases: lines from 1 to a million, and a severity as `security.json` names them. The security stage's instruction names the severity followed up when a try fails as `not_fixed`, and the template's `AGENTS.md` says it is `high` unless the instruction names another. `ReleaseSettingsTest` proves the reading, `ReleaseTest` proves warning at the size set and following up from the severity set, and OfficeBootstrap's `ConfigurationTest` proves the published, local and end to end configurations each give valid values. `README.md` and `run-image.sh` give them as the configuration does.
    15. **Quick prototyping.** OfficeAssistant starts OfficeBuild's MCP server for prototyping, where `build` runs no tests and `check` is not offered, and for releasing, with both. The template's `AGENTS.md` says the person's trying checks each change. Tried first: how long the mock's and a real AI's turns take with and without, so the gain is measured.
       Done. Decided on 7 December 2026: no test runs while prototyping. Quick turns are what give the person velocity, and quality matters most at the release, so nothing breaks before going live. When the person says something is not working, the AI looks at the application in its window, through the window's tools, and fixes it. So a real AI's turns were not measured. The tools alone show the gain: on the template, with the cache warm, `build` takes 9 seconds without tests and 26 with them, and `check` 28, so each check saved is about 20 seconds, more as an application gains tests.
       OfficeBuild's MCP server takes `--prototyping`: `build` then never runs tests and offers no `tests`, and `check` is not offered. OfficeAssistant starts it so while prototyping, and without it while releasing, reading which from Git when it starts the server in a project, so a restart mid release still offers `check`. `Release` has it serve releasing as each run starts, and prototyping just before the run ends, unless paused, starting it again only when that changes. The application is stopped first, and started again as the run ends. Each of the release's turns has an AI session of its own, so it always meets the tools served. When a release goes back or is cancelled, the page starts a new AI session for the conversation, still showing all that was said, as the one before was connected to the server that stopped. The template's `AGENTS.md` says to write and run no tests while prototyping, that the person's trying checks each change, and to look at the window when the person says something is not working. The prompts of `OfficeAI_Claude` and `OfficeAI_Gemini` no longer tell the AI to run `check` after each change, but to build as the application's guide says. OfficeBuild's `OfficeBuildMcpTest` proves prototyping offers no `check` and runs no tests even when asked, `McpProcessTest` proves the server is started again only when what it serves changes, and `ReleaseTest` proves what is served as a run starts, pauses, carries on, ends and is cancelled. OfficeBootstrap's build test now builds without tests while prototyping, even when the mock asks for them, tries a change its tests do not yet match, has the AI look at the window before a fix, and checks no test ran.
    16. **End to end.** After sign in is added, the build test presses release. The mock writes a test, makes the change again cleanly, and reports one finding fixed. The test checks the tests stage's commit on the change's branch, the release branch's two commits holding none of the prototype's, that `tests` stayed as written, `release.json`, `security.json` and `quality.json`, and that the page reaches the end of the run. The security stage's attack is checked against the requests the application answered. The clean code stage first ends in `signed_out`: the test checks the page pauses with its message, signs the mock in, presses Carry on, and checks the tests stage was not asked again. A second change fails its tests stage three times, writing a test that passes without the change, and the test checks the page goes back to prototyping with its reason, the change's branch as it was, and no release branch. A third release is cancelled while paused, and the test checks the warning and the prototype as it was. A change that only alters wording releases with `tests.json` saying `looks_only`. A turn ending in `busy` is tried again by itself. A change made large is warned of, and Release anyway starts it.
11. **Final review and going live,** with the limit on lines changed set in OfficeBootstrap's configuration. Final review shows when no test was added, with the reason in `tests.json`. The first release asks its choices as going live starts: AWS and the Region, which the AI suggests and the person confirms, written to the application's `pom.xml`, and where the code is kept. Its tests use a bare repository for where the code is kept, as in [Testing this flow](#testing-this-flow). Setting up a real account is tried by hand in step 13.
12. **Running costs,** as in [Running costs](#running-costs), once going live puts an application on AWS. In this order:
    1. **This plan,** written in detail here, with the choices still open: how often costs are read and where they are kept, the Budget's amount, and how a trend is worked out from a few months.
    2. **Tried first,** by hand, in a real AWS account with a live application: the application's tag as a cost allocation tag, which AWS takes up to a day to start using, Cost Explorer by that tag, the Free Tier usage and its forecast, and a Budget's email.
    3. **OfficeCloud:** every resource a component describes carries the application's tag, so its costs are told apart.
    4. **OfficeBuild:** the goal `officebuild:costs` and the MCP tool `costs`, with fixed statuses, so a developer and the AI see the same.
    5. **OfficeTemplate:** `AGENTS.md` tells the AI to ask `costs` before a design choice that changes what the application uses, and to say what a change may cost to run.
    6. **OfficeAssistant:** the dashboard, the Budget at going live, and the heads up from the trend, with the offer of help.
    7. **End to end,** with a stand in for AWS's costs, as AWS Emulator has none: the dashboard, the AI asking `costs`, and the heads up once a trend passes an allowance.
13. **Level 2 verification,** a real AI taken through this whole flow by hand.
14. **Publish everything,** once the end to end test and the Level 2 verification pass locally. Each release job is written in its step, and first run here, in this order:
    1. **Maven Central:** OfficeCloud, then the template, naming OfficeCloud's Vite plugin, then OfficeBuild, whose `PlatformTemplateTest` checks the template it names agrees with it. The template's release only packages its files, so needs no platform.
    2. **npm:** the Vite plugin, by a job in OfficeCloud's release using npm's trusted publishing from GitHub Actions, so no token is stored. The first version is published once by hand, then the package is linked to the workflow. Before that, the coordinator turns on two factor authentication for the npm account and enforces it for the organisation.
    3. **Wait a day,** as pnpm refuses a package published in the last day, so the platform pins the plugin only after that.
    4. **The images:** OfficeAssistant and each AI, pinned in OfficeBootstrap's configuration.
    5. **OfficeBootstrap's configuration,** whose `site.yml` runs the tests again against what was published, before people get it.

    Then the template's own CI is added, and every repository's CI builds against the published versions. Each release of OfficeCloud, OfficeBuild and the template checks what it depends on for known flaws, CVEs, so a flaw is fixed in a security release, which people get by upgrading. Checks needing AWS itself, such as the usage lines in a real log group, are made by deploying to an AWS account, along the way or here.
