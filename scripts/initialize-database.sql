\set ON_ERROR_STOP on
\getenv app_password HMJAI_DB_PASSWORD
SELECT format('CREATE ROLE hmjai LOGIN PASSWORD %L', :'app_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'hmjai') \gexec
SELECT 'CREATE DATABASE hmjai OWNER hmjai'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'hmjai') \gexec
SELECT 'CREATE DATABASE hmjai_test OWNER hmjai'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'hmjai_test') \gexec
ALTER DATABASE hmjai SET search_path TO hmjai, public;
ALTER DATABASE hmjai_test SET search_path TO hmjai, public;
\connect hmjai
CREATE SCHEMA IF NOT EXISTS hmjai AUTHORIZATION hmjai;
CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;
GRANT USAGE ON SCHEMA public TO hmjai;
\connect hmjai_test
CREATE SCHEMA IF NOT EXISTS hmjai AUTHORIZATION hmjai;
CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;
GRANT USAGE ON SCHEMA public TO hmjai;
