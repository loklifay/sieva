# Contributing

Thank you for wanting to help. Before you write any code, a fair warning.

## Ideas first, code rarely

Sieva is built by one person with strong opinions about how it should look and behave.
**Pull requests are rarely merged as they are.** More often a good one is read, closed, and its idea is
reimplemented to fit the rest of the code. This is not a judgement on your work. It is the cheapest way
to keep one consistent design.

What helps the most:

- **Bug reports** with steps to reproduce, the version and the device.
  Use the [bug form](https://github.com/loklifay/sieva/issues/new/choose).
- **Ideas**, with the problem they solve rather than only the solution.
  Post them in [Discussions › Ideas](https://github.com/loklifay/sieva/discussions/new?category=ideas).
- **Photos that are grouped wrong**: two different shots put together, or obvious copies that were
  missed. Say which method and similarity you scanned with. Describe the photos, and attach them only if
  they are yours to share and show nothing private.
- **Testing on devices we lack**: other makers' galleries and trash, Android 8 to 10, partial photo
  access on Android 14 and newer.
- **Better translations.** Apart from English and Russian, no native speaker has read them yet. A
  wording fix in `app/src/main/res/values-<language>/strings.xml` is the one pull request that needs no
  issue first. Keep the `%1$d`-style arguments and the `<plurals>` categories as they are.

## If you still want to send a pull request

1. Open an issue first and wait for a "yes, go ahead". A pull request without one may be closed unread.
2. Keep it small and about one thing.
3. Run the gate before pushing:
   `./gradlew :app:compileDebugKotlin :app:detekt :app:testDebugUnitTest :engine:test :engine:detekt`.
   Follow the style of the code around your change, and keep comments rare and short.
4. Every user-visible string is a resource in `values/strings.xml` and in every `values-*/strings.xml`
   translation, in the same order; a count goes into `<plurals>`. A translation may stay in English if
   you cannot translate it. `StringResourcesTest` fails when the files drift apart.
5. The `engine` module stays plain Kotlin: nothing from Android goes into it. A change to how duplicates
   are found or which copy is kept comes with a test, because it decides which photos survive.

## Licensing of contributions

Every contribution is made under the [Contributor License Agreement](CLA.md). In short: you keep your
copyright, and the project may distribute your work under any licence it chooses, while it always stays
available under an open source one. You agree by ticking the box in the pull request.

## Security

Never report a vulnerability in a public issue or pull request. See [SECURITY.md](SECURITY.md).
