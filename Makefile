.DEFAULT_GOAL := help

ANDROID := ./gradlew --no-daemon

.PHONY: help setup fmt fmt-check check screenshots validate release e2e

help: ## Show available commands
	@awk 'BEGIN {FS = ":.*## "} /^[a-zA-Z_-]+:.*## / {printf "%-12s %s\n", $$1, $$2}' $(MAKEFILE_LIST)

setup: ## Install the pinned tools with mise
	mise install

fmt: ## Format Markdown and Kotlin
	mise exec -- rumdl fmt .
	$(ANDROID) ktfmtFormat

fmt-check: ## Check Markdown and Kotlin formatting
	mise exec -- rumdl check .
	$(ANDROID) ktfmtCheck

check: fmt-check ## Fast checks plus every module's unit tests and screenshot verification
	$(ANDROID) :core:test :trackers:test :app:verifyRoborazziDebug

screenshots: ## Record screenshot test baselines
	$(ANDROID) :app:recordRoborazziDebug --tests 'com.azusachino.hako.screenshot.*'

validate: check ## Check plus lint, debug APKs and release R8 assembly
	# Lint reads the generated release sources, so it must not share a run with the build writing them.
	$(ANDROID) :app:lintDebug
	$(ANDROID) :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease

release: ## Build and verify the signed, R8-optimized release APK
	./scripts/release.sh $(GRADLE_ARGS)

e2e: ## Run the instrumented journey on the device named by ANDROID_SERIAL
	@test -n "$(ANDROID_SERIAL)" || { echo 'Set ANDROID_SERIAL to the task-owned emulator serial' >&2; exit 2; }
	$(ANDROID) :app:connectedDebugAndroidTest
