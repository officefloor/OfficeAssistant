# OfficeAssistant

An AI assistant that is a small business's own IT team for its online presence.
It runs inside Docker on the person's computer, and coordinates OfficeCloud's MCP server, which coordinates every other MCP server, to build, try and deploy the business's applications.

Public repository: https://github.com/officefloor/OfficeAssistant. Licence: Apache 2.0.

## Read first

The decisions behind OfficeAssistant are in OfficeCloud's [docs/decisions.md](https://github.com/officefloor/OfficeCloud/blob/main/docs/decisions.md), locally `~/OfficeCloud/docs/decisions.md`: the Decided rows on OfficeAssistant, and open questions 45 and 47 to 51.

## Where this fits

OfficeAssistant is the third of three projects built on OfficeFloor: OfficeCloud, then OfficePayment, then OfficeAssistant.
It depends on them. They never depend on it.
It builds and deploys only with OfficeCloud's own tools. Setting up AWS accounts, deploying and removing belong to OfficeCloud.

## The people it serves

Often non technical. So:

* Every step is plain and fixed, never a sequence the AI decides.
* Messages are plain words, saying what happened and what to do next.
* Nothing costs money without the person approving it first, and nothing surprises them with a bill.
* The person signs in to each service themselves, agrees to terms themselves, and types passwords themselves, on a page the AI never sees.

## Rules

The rules of OfficeCloud apply here too: see `~/OfficeCloud/CLAUDE.md`. In particular:

* Secrets never appear in logs, error messages, `toString` output, code or repositories.
* All dependencies must be Apache 2.0 compatible. No telemetry.
* Java, with tabs. Match the surrounding style.
* The same writing style for documents and replies: short sentences, no dashes in prose, plain words.

## Status

`bootstrap`, the program the person downloads: Java, made into one native executable for each system with GraalVM, built on each system by GitHub Actions, with `jpackage` the fallback. Proven on Linux first, then Windows, then Mac. Not started.

Commit directly to `main`, only when asked.
