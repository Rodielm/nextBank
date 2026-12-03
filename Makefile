.PHONY: env up down reset ps aws-init build test demo demo-security demo-saga e2e demo-block run bench-locking

ENV_VARS := POSTGRES_PASSWORD NEXTBANK_DB_PASSWORD KEYCLOAK_ADMIN_PASSWORD TRANSFER_CLIENT_SECRET RISK_CLIENT_SECRET NEXTBANK_DEMO_PASSWORD

env: ## Create or complete .env with random dev secrets (never committed; existing values are kept)
	@touch .env
	@chmod 600 .env
	@for v in $(ENV_VARS); do \
	  grep -q "^$$v=" .env || { echo "$$v=$$(openssl rand -hex 16)" >> .env; echo "generated $$v"; }; \
	done

up: env ## Start local infrastructure and create the messaging topology
	docker compose up -d --wait
	@# idempotent: also creates databases added after the volume was first initialised (e.g. risk_db)
	docker compose exec -T postgres bash /docker-entrypoint-initdb.d/01-databases.sh
	./infrastructure/aws-local/init.sh

aws-init: ## (Re)create topics, queue and DLQ on the emulator; idempotent
	./infrastructure/aws-local/init.sh

down: ## Stop local infrastructure (keeps data)
	docker compose down

reset: ## Stop and DELETE all local data volumes
	docker compose down -v

ps:
	docker compose ps

SERVICES := account-service transfer-service notification-service customer-service risk-service

build: ## Build every service jar (tests skipped)
	@for s in $(SERVICES); do echo "== $$s"; (cd services/$$s && ./mvnw -q -B -DskipTests package) || exit 1; done

test: ## Run every service's test suite (needs Docker for Testcontainers)
	@for s in $(SERVICES); do echo "== $$s"; (cd services/$$s && ./mvnw -B test) || exit 1; done

demo: ## Run the event-driven failure-recovery demo against the real services (needs `make up` and `make build`)
	./scripts/demo-events.sh

demo-security: ## Try to break the security of the real services and Keycloak (needs `make up` and `make build`)
	./scripts/demo-security.sh

demo-block: ## Customer block reaches the ledger through events: no outgoing money, still receives, unblock restores (needs `make up` and `make build`)
	./scripts/demo-block.sh

demo-saga: ## Risk-reviewed transfers on the real services: reserve, assess, settle, compensation, risk down, crash, expiry (needs `make up` and `make build`)
	./scripts/demo-saga.sh

e2e: ## Browser end-to-end test of the Angular app on the real services (needs `make up`, `make build`, and npm ci + playwright install in frontend/)
	./scripts/e2e-frontend.sh

bench-locking: ## A-08 locking benchmark, full profile (~35 min, needs Docker; results in benchmarks/locking/results)
	cd benchmarks/locking && ./mvnw -q -DskipTests package && java -jar target/locking-benchmark.jar --profile full --out results

run: ## Run the five services and the web app in this terminal (needs `make up` and `make build`); Ctrl-C stops them
	./scripts/run-local.sh
