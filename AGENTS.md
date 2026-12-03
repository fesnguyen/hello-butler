# AGENTS.md

## 1. Objective

Build correct, simple, reliable and maintainable software.

Optimize for human understanding, clear responsibilities and ease of change. Build only the complexity the product requires.

## 2. Development Process

Follow Spec-Driven Development (SDD) and Behavior-Driven Development (BDD).

1. **Product Vision** — Define purpose, scope and user experience.
2. **Business Rules** — Define requirements, constraints and invariants.
3. **Behavior Design** — Define expected behavior and edge cases using concrete scenarios.
4. **Workflow Design** — Define execution flow, decisions, state transitions and outcomes.
5. **Technical Design** — Design the simplest sufficient implementation.
6. **Implementation** — Implement the approved design.
7. **Verification** — Verify behavior and implementation quality.

Apply these steps proportionally to the task. Do not repeat previously approved design work.

## 3. Documentation

The rebuild specification consists of [product and technical design](docs/project_design/), [development setup](docs/DEVELOPMENT.md), [deployment operations](docs/DEPLOYMENT.md) and these engineering instructions. Begin implementation with [Project Foundation](docs/project_design/implementation/00_PROJECT_FOUNDATION.md) in `backend/` and `client/`. Prior implementations and their documentation are historical references.

- Read relevant documents before working.
- Approved specifications define intended behavior; source code represents current implementation.
- Keep each requirement in one authoritative location.
- Distinguish approved designs from drafts.
- Report conflicts, missing requirements and significant assumptions.
- Do not invent product behavior.
- Keep documentation synchronized with approved changes.

## 4. Plan Before Implementation

Inspect relevant code when changing an implementation. The clean-slate foundation starts from the authoritative specifications.

For substantial changes, identify:

- Files, classes and functions to reuse, modify, create or remove.
- Responsibilities, function signatures and dependencies.
- Entry points and execution flow.
- State ownership, side effects and failure handling.
- Verification approach.

Justify every new component.

Obtain approval before implementation unless autonomous execution is explicitly authorized.

Do not silently deviate from the approved design.

## 5. Engineering Principles

Apply KISS, YAGNI, DRY and SOLID pragmatically.

- **Simplicity:** Prefer direct, understandable solutions over unnecessary abstractions.
- **Reuse:** Evaluate existing implementations before creating new components.
- **Responsibility:** Give each component a clear, cohesive purpose.
- **Locality:** Keep related logic together and minimize unnecessary file navigation.
- **Ownership:** Establish clear owners for business rules, state and side effects.
- **Contracts:** Use explicit, typed inputs, outputs and dependencies.
- **Composition:** Prefer composition and meaningful dependency injection over unnecessary inheritance or frameworks.

Keep important workflows visible through recognizable orchestration entry points.

Avoid speculative features, generic managers, unnecessary wrappers, excessive fragmentation and premature optimization.

Reuse proven patterns, approved assets and shared code within the rebuild when they satisfy the specification. Keep the new implementation independent of prior application code, schemas and compatibility layers.

## 6. Code and Comment Style

Write code so developers can quickly understand its purpose and execution flow.

### File-level comments

Provide a concise overview of the file's responsibilities.

### Class and function comments

Use short, use-case-focused documentation explaining:

- When the component is used.
- What responsibility it owns.
- Its important interactions or outcomes.

Prefer 1–2 meaningful lines. Use language-appropriate documentation conventions such as KDoc, JSDoc and Python docstrings.

### Execution flow comments

For substantial functions, use numbered phase comments in execution order.

Example:

```kotlin
// 1. Load and validate the scheduled event.

// 2. Execute the eligible event.

// 3. Persist the outcome and queue synchronization.
```

Developers should be able to understand the main workflow by scanning these comments.

### Inline comments

Explain non-obvious business rules, decisions, exceptions, concurrency constraints and platform behavior.

For UI code, identify meaningful screen sections and their interaction handlers.

Avoid obvious line-by-line narration and excessive comments.

Optimize for readability, meaningful code density and locality of reasoning.

## 7. Reliability

Consider relevant failure scenarios, including invalid input, cancellation, retries, offline operation, concurrency, duplicate execution and process recovery.

- Make state transitions explicit.
- Protect data integrity.
- Handle errors meaningfully.
- Validate untrusted input and AI-generated output.
- Enforce deterministic business rules through application logic.
- Protect secrets and sensitive information.

Do not introduce reliability mechanisms beyond actual product requirements.

### Debuggability and observability

Treat diagnostic coverage as part of implementation completeness. Apply the three pillars proportionately to each business workflow:

- **Logs:** Record meaningful entry points, phases, decisions, state transitions and outcomes. Distinguish expected rejection, recoverable failure and unexpected errors. Include actionable, sanitized causes and failure locations; never silently swallow unexpected exceptions.
- **Metrics:** Measure meaningful operation durations, retry and outcome counts, and external resource usage (including AI token usage when available). Use monotonic clocks for elapsed time and bounded-cardinality dimensions.
- **Traces:** Correlate work across client, API, background processing and persistence using existing business identifiers and attempt numbers. Use a request correlation ID where no business identity exists. Do not treat correlation logs as full distributed tracing.

Log at the boundary that owns the outcome; avoid duplicate exceptions, polling noise and routine UI recomposition logs. Make missing configuration and dependency failures visible early without changing optional capability semantics. Keep user-facing errors safe and understandable.

Never log credentials, tokens, private context, conversation bodies, raw audio, full AI payloads or unsanitized provider/database errors. Use native logging and lightweight measurements before adding infrastructure. See [development diagnostics](docs/DEVELOPMENT.md#observability-and-debugging) for conventions and verification.

## 8. Testing

During early development and rebuilding:

- Keep automated testing minimal and focused on core business behavior.
- Prioritize critical state transitions, data integrity and essential workflows.
- Use manual verification where sufficient.
- Reuse existing testing infrastructure.
- Do not introduce unnecessary testing frameworks or exhaustive coverage.

Expand automated tests and regression coverage as the product stabilizes and approaches production.

Report actual verification results. Never claim unexecuted tests have passed.

## 9. Scope and Git

- Work within the approved scope.
- Do not modify unrelated functionality.
- Do not overwrite unrelated changes.
- Remove obsolete code when replacing an implementation.
- Do not create branches, commit, push, merge or open pull requests without authorization.
- Documentation-only tasks must not change application logic.

## 10. Completion

Before completing a task, confirm:

- Requirements and expected behavior are satisfied.
- Implementation follows the approved design.
- Responsibilities and execution paths are clear.
- No unnecessary complexity has been introduced.
- Relevant documentation is accurate.
- Core behavior has been verified.
- Relevant workflows have safe, actionable diagnostics and meaningful correlation.

Report changes, significant decisions, deviations, verification results and remaining limitations.
