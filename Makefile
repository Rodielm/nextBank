.PHONY: env up down reset ps aws-init

env: ## Generate a local .env with random dev passwords (never committed)
	@test -f .env && echo ".env already exists" || { \
	  printf "POSTGRES_PASSWORD=%s\nNEXTBANK_DB_PASSWORD=%s\n" \
	    "$$(openssl rand -hex 16)" "$$(openssl rand -hex 16)" > .env; \
	  chmod 600 .env; echo ".env created"; }

up: env ## Start local infrastructure and create the messaging topology
	docker compose up -d --wait
	./infrastructure/aws-local/init.sh

aws-init: ## (Re)create topics, queue and DLQ on the emulator; idempotent
	./infrastructure/aws-local/init.sh

down: ## Stop local infrastructure (keeps data)
	docker compose down

reset: ## Stop and DELETE all local data volumes
	docker compose down -v

ps:
	docker compose ps
