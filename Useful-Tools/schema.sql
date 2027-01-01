-- Empty UsefulTools database structure. The Dockerfile loads this into a new
-- SQLite volume. Structure only: never add account, vault or other user rows.

BEGIN TRANSACTION;

CREATE TABLE IF NOT EXISTS generator_table (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  password VARCHAR(500) NOT NULL,
  number_count INTEGER,
  special_character_count INTEGER,
  lowercase_count INTEGER,
  uppercase_count INTEGER,
  generated_timestamp TIMESTAMP NOT NULL,
  username TEXT NOT NULL DEFAULT '');

CREATE TABLE IF NOT EXISTS user_table (
  username VARCHAR(500) NOT NULL,
  hashed_password VARCHAR(5000) NOT NULL,
  failed_attempts INTEGER DEFAULT 0, locked_until    TEXT, created_date TEXT);

CREATE TABLE IF NOT EXISTS expr_table (
  expr varchar(50000) not null,
  ans varchar(50000) not null
);

CREATE TABLE IF NOT EXISTS encryption_table (
  username          TEXT NOT NULL,
  platform          TEXT NOT NULL,
  encrypted_password TEXT,
  private_key       TEXT,
  created_date      TEXT,
  PRIMARY KEY (username, platform)
);

CREATE TABLE IF NOT EXISTS emi_calculations (
  id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL,
  principal REAL, annual_rate REAL, tenure_months INTEGER,
  emi REAL, total_amount REAL, total_interest REAL, calculated_at TEXT);

CREATE TABLE IF NOT EXISTS tax_calculations (
  id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL,
  gross_income REAL, regime TEXT, taxable_income REAL,
  total_tax REAL, net_income REAL, calculated_at TEXT);

CREATE TABLE IF NOT EXISTS ci_calculations (
  id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL,
  principal REAL, annual_rate REAL, time_years REAL, frequency TEXT,
  final_amount REAL, interest_earned REAL, calculated_at TEXT);

CREATE TABLE IF NOT EXISTS salary_calculations (
  id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL,
  basic_salary REAL, gross_salary REAL, total_deductions REAL,
  net_salary REAL, calculated_at TEXT);

CREATE TABLE IF NOT EXISTS calc_history (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  username      TEXT    NOT NULL,
  expression    TEXT    NOT NULL,
  result        TEXT    NOT NULL,
  calculated_at TEXT    NOT NULL
);

CREATE TABLE IF NOT EXISTS password_history (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  username        TEXT    NOT NULL,
  hashed_password TEXT    NOT NULL,
  created_at      TEXT    NOT NULL
);

CREATE TABLE IF NOT EXISTS password_table (
userid INTEGER PRIMARY KEY AUTOINCREMENT,
  username           TEXT NOT NULL,
  platform           TEXT NOT NULL,
  encrypted_password TEXT,
  hashed_password    TEXT,
  created_date       TEXT,
  UNIQUE (username, platform)
);

CREATE TABLE IF NOT EXISTS regex_patterns (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  username TEXT NOT NULL,
  pattern TEXT NOT NULL,
  description TEXT,
  category TEXT,
  example_string TEXT,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL,
  UNIQUE(username, pattern)
);

CREATE TABLE IF NOT EXISTS schema_templates (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL UNIQUE,
  description TEXT,
  schema_json TEXT NOT NULL,
  category TEXT,
  is_public INTEGER DEFAULT 1,
  created_by TEXT,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS tool_recommendations (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  username TEXT NOT NULL,
  tool_path TEXT NOT NULL,
  tool_name TEXT NOT NULL,
  usage_count INTEGER DEFAULT 1,
  last_used_at TEXT NOT NULL,
  UNIQUE(username, tool_path)
);

COMMIT;
