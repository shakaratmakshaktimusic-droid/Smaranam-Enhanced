# Safe automated content-protection testing

## Purpose

Run repeatable regression checks without manually opening or watching explicit material. The test fixtures are short synthetic text labels and metadata, not real explicit media.

## What is automated today

`InAppAdultFilterEngineTest` exercises the existing production text/metadata classifier:

- ordinary educational text remains allowed;
- empty input remains allowed;
- a synthetic suggestive-scene label is flagged;
- an age-restriction warning is flagged;
- Unicode compatibility normalization does not bypass text matching;
- an approved YouTube channel does not override unsafe video metadata;
- the unknown-site classifier respects whether the Adult category is enabled.

These tests execute the actual Kotlin classifier code. They do not claim to measure image or video-frame recognition.

## Run locally

From the repository root:

```bash
./gradlew --no-daemon testDebugUnitTest
```

The JUnit XML report is written under:

`app/build/test-results/testDebugUnitTest/`

## GitHub Actions

The Android CI workflow runs unit tests on pushes to `feat/**`, pull requests targeting `main`, and manual dispatches. It uploads the unit-test XML reports as the `android-unit-test-reports` artifact for seven days, including when tests fail.

## What still needs a separate implementation

The inspected production path currently classifies accessible text, titles, snippets, URL metadata, maturity labels, and website signals. This suite does not establish visual recognition of image pixels or video frames.

Before adding visual tests, the image/video classifier must expose a small deterministic interface that accepts in-memory test input and returns structured labels/scores. Then add a curated synthetic fixture set and assert:
- expected category and confidence threshold;
- safe-content false-positive rate;
- deterministic blocking decision from classifier output;
- bounded inference time and memory use on supported devices.

Do not use real explicit material for manual testing. Synthetic, non-explicit fixtures and automated CI are the default.
