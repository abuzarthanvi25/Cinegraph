# Native Virtual Lab deployment checklist

Do not deploy until the team has received its VM addresses/credentials and verified the
dataset and application locally. No Docker in production.

| VM | Services |
|---|---|
| VM1 | mongod, Neo4j 5, Java 21 application |
| VM2 | mongod |
| VM3 | mongod |

1. Install the same supported MongoDB 8 release on all three VMs, Neo4j 5 and Java 21 on
   VM1, using the official OS-appropriate packages. No passwords in the repository.
2. On the secure private network, allow TCP 27017 only between replica members and the
   API VM; restrict Bolt 7687 to the API VM. Block public database access. Configure TLS
   where available and expose the web UI through HTTPS or the university's secure network.
3. Generate one strong replica-set shared keyfile securely (for example
   `openssl rand -base64 756`), copy it to all members using an authorized secure channel,
   owner mongodb, mode 0400. Use the config example with each actual private address.
   Never commit the keyfile. Start all three mongod services.
4. Via localhost exception on VM1, run the edited init-replica.js with mongosh. Wait for
   election, create a first administrative account in admin using passwordPrompt(), then
   authenticate and create separate application and loader accounts. Grant application
   readWrite on the chosen application DB, and clusterMonitor in admin only if needed for
   replica health; grant loader the necessary staging privileges. Do not use root in API.
5. On VM1 configure Neo4j listen addresses and authentication; replace the initial password.
   The Neo4j instance must be dedicated to this project. Back up Neo4j (watchlists cannot
   be restored from Mongo alone).
6. Run the ETL on adequately sized storage following databases/dataset/README.md. Load both
   stores into dedicated staging targets using databases/import/README.md. The selected
   Mongo DB may serve as the initial application DB only after counts and cross-store
   checks pass; stop offline import before enabling runtime writes.
7. Build with deploy/vm/build-and-deploy.sh on a machine with JDK 21, Maven access and Node.
   Transfer the resulting JAR to `/opt/cinegraph/cinegraph.jar` using authorized SSH.
   Create a dedicated cinegraph system user, and read-only application files.
8. Set the env file's actual database URIs, strong JWT secret and optional bootstrap account.
   Install the supplied service unit, daemon-reload, enable/start cinegraph. Remove bootstrap
   password from the environment file after confirming registration, then restart.
9. Verify API health, administrator health and a sample of all queries before presenting.
   Follow docs/TEST_PLAN.md for fault injection against isolated lab instances, and record
   actual timing, replica primary address and observed backlog. Never run destructive tests
   on another team's database.

Primary reads are used for repeatable user actions and current-state replay. The API sets
majority+journal transaction writes. Single Neo4j instance is a known availability limitation.
No VM installation or failover measurement is claimed by this checklist.
