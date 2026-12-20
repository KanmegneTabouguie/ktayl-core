# Contract numbering

Use **CP-26-0048291** on customer documents for a commercial property contract
first effective in 2026. Staff can read the line and original effective year
over the phone. The seven-digit serial distinguishes contracts in that cohort.

| Underwriting product code | Line at first activation | Example contract number |
| --- | --- | --- |
| COMM_PROP | Commercial property | CP-26-0048291 |
| MARINE | Marine | MA-26-0048292 |
| ENGINEERING | Engineering | EN-26-0048293 |
| FIN_LINES | Financial lines | FL-26-0048294 |

## Which identifier to use

- **Policy ID** (`id`, UUID) identifies the Core record for lifecycle operations.
- **Integration reference** (`policy_number`, currently `UW-` plus 12 uppercase
  hexadecimal characters) stays unchanged. Underwriting derives it from the quote
  in `app/bind/service.py` before create, resolves a 409 by exact lookup and
  publishes it on bound-risk. Billing uses it for ingestion and invoice uniqueness
  (ADR-003 and ADR-015). Reformatting it in Core would break retries and matching.
- **Contract number** (`contract_number`) is the public reference for
  search, correspondence and attestations. Show both references to staff with
  explicit labels. Keep accepting existing references indefinitely.

## Issuance rules

1. Leave the contract number empty through draft and submission. Product and
   dates can change in draft. At first activation, snapshot the mapped line
   and the last two digits of the effective year. Keep full dates on documents.
   For unmapped products use reserved prefix **OT** and flag for mapping review.
2. Allocate a serial from 0000001 through 9999999 per prefix and two-digit
   year in the policy schema. Use an atomic counter update and a unique
   constraint on the full number. Persist the number, activation and audit
   entry in one transaction under a lock on the policy row. A second activation returns 409.
   Read the existing assignment with GET /v1/policies/{id}. Never wrap or
   reuse issued numbers. Alert before capacity runs out and stop issuance at exhaustion.
3. Preserve the number through amendments, cancellation and expiry. Route
   current work using stored product and territory data. The prefix describes
   original issuance. Omit jurisdiction until bind supplies a reliable territory.
4. When renewal support arrives, link terms explicitly to the contract and
   show **Term 00**, **Term 01** separately. A new quote alone cannot establish
   renewal lineage. Keep each term's billing reference distinct.

## Rollout and checks

V19 adds a nullable field. GET /v1/policies?contract_number=cp260048291
returns the existing list envelope with zero or one matching record. Supplying
both number parameters or a malformed contract number returns 400.
Normalize case and optional hyphens only for this search. Require the existing
access checks because serials are predictable. Leave historical records on their
existing references unless original issuance data can be verified for backfill.

Test all four mappings, unknown products, draft changes across New Year,
concurrent activations of the same and different policies, exhaustion and
rollback. Replay a legacy bind through 409 resolution and bound-risk ingestion
and verify one policy and one invoice. Confirm both searches return the same
UUID for newly activated contracts.
