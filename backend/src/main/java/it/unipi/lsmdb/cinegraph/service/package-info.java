/**
 * Services: all business logic (AGENTS.md §5).
 * The only layer that coordinates MongoDB and Neo4j. Writes go to MongoDB first, then Neo4j,
 * with compensation or a logged inconsistency if the Neo4j write fails.
 */
package it.unipi.lsmdb.cinegraph.service;
