# OfficeAI_OpenAI, the plan

OpenAI as an AI a person can choose, for the many who already have ChatGPT.
Approved on 26 December 2026. Steps 2 to 4 were done on 29 December 2026, in `OfficeAI_OpenAI`, tested against a stand in for OpenAI. Step 1 waits for Daniel to sign in, now in the image itself rather than the trial's program.

## What OpenAI allows

From OpenAI's own pages, read on 26 December 2026.

| Way of signing in | Who pays | Free to try |
| --- | --- | --- |
| Continue with ChatGPT | The person's ChatGPT plan, with no key to copy | Not that we can rely on. OpenAI names Plus and Pro only |
| An API key | Credit bought first, at least US$5, which expires after a year | No |

* **An app like ours may offer it.** [Sign in with ChatGPT](https://developers.openai.com/siwc/token-sharing-open-source) lets open source apps, running on the person's own computer, use the person's plan. OpenAI's [quickstart](https://developers.openai.com/siwc/quickstart) says it is "available to all open-source partners and selected private clients". Only a paid or remotely hosted app must fill in a form.
* **No secret is needed.** The [sign in](https://developers.openai.com/siwc/token-sharing-open-source/sign-in) uses a client id OpenAI publishes, with our name given beside it.
* **The plan's limit is shared.** What OfficeAssistant uses comes out of the same limit as the person's ChatGPT. They can cap each app in ChatGPT's settings.
* **The free ChatGPT plan is not named.** An account that may not use it is answered `subscription_sharing_user_not_eligible`. Codex, OpenAI's own coding tool, is [included with the free plan](https://help.openai.com/en/articles/11369540), but that is OpenAI's own app, not ours.

So OpenAI goes under **Needs payment before you start**, until a trial with a free account shows otherwise.

## Beside the other choices

OfficeBootstrap lists each AI under Free to try, or Needs payment before you start. OfficeAssistant is the framework around the AI, so it favours none: only the order differs.

| AI | Listed under | Why |
| --- | --- | --- |
| Gemini | Free to try | A free key, with no payment. Its [terms](https://aistudio.google.com/docs/terms) allow only the paid service for people in the European Economic Area, Switzerland and the United Kingdom |
| Copilot, not built | Free to try, if a trial proves it | [Copilot Free](https://github.com/features/copilot/plans) needs no card, and includes its command line and agent. GitHub gives no figure for how much. Its SDK can be used by another app with the person's own sign in, though no page says plainly that a free account may |
| Claude | Needs payment | Anthropic's API has [no free tier or trial](https://platform.claude.com/docs/en/about-claude/pricing), with at least US$5 of credit bought first. Claude Code needs a paid plan |
| OpenAI, not built | Needs payment | As above |

So OpenAI reaches people who already pay for ChatGPT. It does not add a way to start at no cost. Copilot may.

## How it is built

A new repository, `~/OfficeAI_OpenAI`, and image, `ghcr.io/officefloor/officeai-openai`, made from `OfficeAI_Gemini`, which is the closest. Nothing changes in OfficeAssistant, as it only knows the [AI interface](ai-interface.md).

* **Its own agent loop, not Codex.** The image calls OpenAI's Responses API in Python, with our own file tools, `ask_person`, OfficeBuild's tools and the web window, as Gemini's does. Codex brings a shell and web search of its own, which our rules do not allow, and its documents do not clearly say the shell can be taken away, nor give a settled way to ask the person a question.
* **Both ways of signing in.** The sign in page offers Continue with ChatGPT first, then an API key for those who prefer it. `authMode` answers `account` or `api_key`, as the interface has already.
* **Signing in works inside the container.** OpenAI sends the browser back to `127.0.0.1`. The AI's browser runs in the same container as the sign in, so it arrives with no port published.
* **Tokens stay in the AI's home,** readable only by its user, renewed as they run out, and never logged. Signing out revokes them with OpenAI.
* **OpenAI's rules for a plan are kept:** every request streams and is not stored by OpenAI, so the image keeps the conversation itself, as Gemini's does.
* **Failures map to the fixed reasons.** None are new:

| OpenAI answers | Reason |
| --- | --- |
| The sign in is refused or can not be renewed | `signed_out` |
| `subscription_sharing_usage_limit_exceeded`, the plan's limit is used up | `billing` |
| `subscription_sharing_user_not_eligible`, the plan is not one that may | `billing` |
| No API credit left | `billing` |
| Too many requests, or OpenAI is not available | `busy` |
| A plan refused for any other reason, such as the country | `billing` |

* **Files the person gives:** images and PDFs as they are where the model reads them, spreadsheets as text, with the code Gemini's image has.

## The order

1. **Prove the sign in,** before anything else, as all depends on it: a small program signs in from a browser in a container, lists the models, and has one conversation using a tool. Tried with a Plus account, and with a free one.
2. **The image:** the agent, both ways of signing in, and its tests against a stand in for OpenAI, as the other images have.
3. **The repository:** its build, release job, Dependabot, and protected `main`, as the other images have.
4. **OfficeBootstrap:** its entry in the local configuration, then the published one once released, with its cost.
5. **Proven with real AI,** with `./e2e/verify.sh`, then an application taken through its whole life.

If step 1 finds Continue with ChatGPT can not be used, the image is built with an API key only. That is worth less, as a person must then open a developer account and buy credit.

## Needed from Daniel

* A ChatGPT Plus account, and a free one, signing in to each himself.
* A repository, `officefloor/OfficeAI_OpenAI`, or the word to make it.
* The name shown to the person. It is **ChatGPT** for now, as OpenAI's sign in calls it that. OpenAI's [brand guidelines](https://openai.com/brand/), read on 29 December 2026, say never to write "powered by ChatGPT" or "powered by OpenAI", which OfficeAssistant writes of each AI. So before it is released, OfficeAssistant is to credit it another way, such as "Using ChatGPT", the words of OpenAI's own [UI guidelines](https://developers.openai.com/siwc/ui-ux-guidelines). ChatGPT's logo is not used, as its terms need reading first.

## Not known yet

* Whether a free ChatGPT account may be used. Step 1 answers it.
* Whether OpenAI limits which countries may use a plan this way. It [lists the countries](https://developers.openai.com/api/docs/supported-countries) its API may be offered in.
* Whether the preview changes. OpenAI describes parts of it as a preview, so it may.
