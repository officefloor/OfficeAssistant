# OfficeAssistant

Your small business's own IT team for its online presence.

OfficeAssistant is an AI assistant that builds, runs and looks after your business's website and applications, talking with you by voice or by typing.
It builds them on [OfficeFloor](https://officefloor.net) and [OfficeCloud](https://github.com/officefloor/OfficeCloud), tries them with you on your computer, and deploys them into your own AWS account, where a small application costs nothing.

You stay in charge of what matters:

* You sign in to each service yourself, such as AWS and Google.
* You approve any terms, and any cost, before it happens.
* You type any password yourself, on a page of OfficeAssistant's own. The AI never sees it.

## Getting started

Download OfficeAssistant for your computer, and run it. That is all.

It checks your computer has Docker, which runs OfficeAssistant, and installs it with you if not.
It then starts OfficeAssistant and opens it in your browser, where you sign in to your AI and start.

Not ready yet: the first version, for Linux, is being built now, then Windows, then Mac.

## What is in this repository

| Folder | Holds |
| --- | --- |
| `bootstrap` | The program you download. It installs Docker if needed, starts OfficeAssistant and opens it in your browser. Java, made into a native program for each system with GraalVM |

The plan and its decisions are in OfficeCloud's [decisions](https://github.com/officefloor/OfficeCloud/blob/main/docs/decisions.md), questions 49 to 51.

## Licence

Apache 2.0. See [LICENSE.txt](LICENSE.txt).
