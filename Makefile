.PHONY: help kafka-up kafka-status kafka-logs kafka-stop backend frontend-install frontend check

ifeq ($(OS),Windows_NT)
PYTHON ?= python
else
PYTHON ?= python3
endif
COMPOSE = $(PYTHON) scripts/compose.py

help:
	@echo "Run make kafka-up, make backend and make frontend in separate terminals."
	@echo "Run make frontend-install once before starting the frontend."
	@echo "Run make up for Compose; local mail settings are read from ignored .env.local."

kafka-up:
	$(COMPOSE) up -d kafka

kafka-status:
	$(COMPOSE) ps kafka

kafka-logs:
	$(COMPOSE) logs --tail=100 kafka

kafka-stop:
	$(COMPOSE) stop kafka

backend:
	cd backend && APIM_KAFKA_ENABLED=true mvn spring-boot:run

frontend-install:
	cd frontend && npm ci

frontend:
	cd frontend && npm start

check:
	cd backend && mvn clean verify
	cd frontend && npm ci && npm run build

.PHONY: up down logs backend-recreate mail-check
up:
	$(COMPOSE) up --build --wait
down:
	$(COMPOSE) down
logs:
	$(COMPOSE) logs --tail=100
backend-recreate:
	$(COMPOSE) up -d --build --no-deps --force-recreate backend
mail-check:
	$(COMPOSE) --check-mail

.PHONY: smoke
smoke:
	python3 scripts/demo-check.py --compose
