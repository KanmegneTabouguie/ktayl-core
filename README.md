# ktayl-core

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-25-blue)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-brightgreen)](https://spring.io/projects/spring-boot)
[![Spring Modulith](https://img.shields.io/badge/Spring%20Modulith-1.4-green)](https://spring.io/projects/spring-modulith)
[![CI](https://github.com/KanmegneTabouguie/ktayl-core/actions/workflows/ci.yml/badge.svg)](https://github.com/KanmegneTabouguie/ktayl-core/actions/workflows/ci.yml)

> The ktayl-solution **insurance-LOB modular monolith** — a single Spring Boot application whose
> business domains are **Spring Modulith modules** (one deployable, one Postgres, schema-per-module),
> designed to run on a self-hosted Kubernetes IS. It integrates with the surrounding platform
> (a **PAS** `ktayl-policy-service`, **ERPNext** GL, **Authentik** SSO) rather than rebuilding
> it. First module: **Billing** — the premium-to-cash link (bound policy → invoice → payment → GL).

---

## Why a modular monolith (not N services)

Per `architecture-strategy.md` (modular-monolith-first): a new insurance business domain is a **module
here**, not a new repo/service/board/pipeline. Boundaries are designed from day one (own interface + own
schema) so a module can later be *extracted* to a service **if** the extraction test justifies it — but
it is not deployed as one by default. For a solo dev this avoids the per-service tax (CI + Kargo + CNPG
+ Helm + netpols + QA gate × N) while keeping clean domain seams. Boundaries are **enforced** by a
Spring Modulith `ApplicationModules.verify()` test, not left to discipline.

## Modules

| Module | Status | Responsibility |
|---|---|---|
| **billing** | 🏗️ MVP in build | Premium invoicing + installments + payments (**Stripe test, SEPA Direct Debit**, webhook-driven); posts double-entry **Journal Entries to ERPNext GL** (adopts the ledger, does not rebuild it). Consumes bound policies from the live PAS. |
| distribution / crm | planned | Next module — broker/CRM intake front door |

## Architecture

![ktayl-core — C4 container view](docs/architecture/img/ktayl-core-container.png)

> **C4 container view**, generated from code ([`docs/diagrams/ktayl_core_container.py`](docs/diagrams/ktayl_core_container.py) — mingrammer `diagrams` + Graphviz). Full write-up: **[C4 — Container view](docs/architecture/c4-container.md)**.

<details>
<summary>Text view</summary>

```
Authentik SSO ─▶ Ingress ─▶ ktayl-core (Spring Boot, one pod set)
                                 │  src/main/java/com/ktayl/core/
                                 │    billing/      (module: api → domain → persistence, schema `billing`)
                                 │    shared/       (cross-cutting: config, security, integration clients)
                                 ▼
   PolicyClient ─────────▶ ktayl-policy-service (PAS, live)   [bound policy: premium, holder, inception, LOB]
   LedgerClient ─────────▶ ERPNext API (GL, live)             [Journal Entry: receivable / premium income / cash]
   PaymentGatewayClient ─▶ Stripe (TEST, SEPA DD)             [PaymentIntent] ──webhook──▶ /webhooks/stripe (signed)
                                 ▼
                         PostgreSQL (one DB, schema-per-module)
```

</details>

| Component | Choice |
|---|---|
| Runtime | Java 25 (LTS) |
| Framework | Spring Boot 3.5 + **Spring Modulith 1.4** (module boundaries + application events + verification) |
| Build | Maven |
| Persistence | Spring Data JPA + **Flyway** (migrations per module), PostgreSQL schema-per-module |
| Integration | `RestClient` → PAS + ERPNext + Stripe (test, SEPA DD; contract-tested) + a signed inbound webhook |
| AuthN | Authentik OIDC (resource-server; the console/portal is SSO-gated) |
| Registry / GitOps | ghcr (prod) + Harbor (dev) · ArgoCD · **Kargo git-Warehouse** (JVM base-layer date breaks NewestBuild) |
| Deploy | GAP wrapper chart `minicloud-gitops/services/ktayl-core/helm/`, ns `ktayl-core` / `ktayl-core-prod` |

## Continuous integration

CI runs on pushes and pull requests to main, weekly, and on manual dispatch.
CodeQL reports Java, Python and workflow findings in GitHub Code Scanning.
Dependency review fails pull requests introducing high or critical vulnerabilities.
Trivy checks source secrets and configuration, then scans the locally built image.
Critical image vulnerabilities fail CI unless listed in `.trivyignore`. The current
exceptions expire after 2026-12-31 UTC. Each successful inventory run retains a
CycloneDX SBOM and unfiltered vulnerability report for 30 days under the
`supply-chain-<commit>` artifact. CI does not publish images.

Dependabot checks Maven, Actions, Docker and diagram dependencies weekly.

## Getting Started

Use JDK 25 and Maven. Verification requires Docker for PostgreSQL Testcontainers.
On macOS with Homebrew, select the project JDK in your shell with
`export JAVA_HOME="$(brew --prefix openjdk@25)/libexec/openjdk.jdk/Contents/Home"`.

```bash
mvn -version                 # confirm Java 25
mvn -B -ntp verify           # tests, module boundaries and Checkstyle
mvn spring-boot:run          # requires a configured PostgreSQL database
```

## Status

Path-C product in planning→build. Planning artefacts: `docs/prd.md`, `docs/architecture.md`,
`docs/architecture/adr/`, `docs/specs/spec-billing-mvp/`. Board: GitHub Project (IS/Insurance LOB).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) — trunk-based, GPG-signed Conventional Commits, module discipline,
full test layers in the Definition of Done.

## License

[MIT](LICENSE)
