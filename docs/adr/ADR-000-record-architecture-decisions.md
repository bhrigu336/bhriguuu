# ADR-000: Record architecture decisions

**Status:** Accepted · **Date:** 2026-08-07

## Context

Switchyard is a long-lived, multi-phase build (blueprint §10) whose value to a
reviewer lies as much in *why* it is built this way as in the code. Senior
engineers read decision records first (blueprint §12).

## Decision

Every architecturally significant decision gets a numbered ADR in `docs/adr/`,
written when the decision is made, never edited after the fact — superseded
decisions get a new ADR that references the old one. Format: Context /
Decision / Consequences, kept short enough to actually be read.

## Consequences

The reasoning trail survives the code it explains, and interview questions of
the form "why X over Y" have a citable answer with a date on it.
