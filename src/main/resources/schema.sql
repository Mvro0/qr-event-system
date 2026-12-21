CREATE TABLE registrations (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL,
  phone TEXT NOT NULL,
  email TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'pending',
  payment_file TEXT NOT NULL,
  note TEXT,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  decided_at TIMESTAMP
);

CREATE TABLE attendees (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  reg_id INTEGER NOT NULL,
  name TEXT NOT NULL,
  email TEXT NOT NULL,
  is_leader INTEGER NOT NULL DEFAULT 0,
  token TEXT NOT NULL UNIQUE,
  email_sent INTEGER NOT NULL DEFAULT 0,
  used INTEGER NOT NULL DEFAULT 0,
  used_at TIMESTAMP,
  scanned_by INTEGER
);

CREATE TABLE volunteers (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL,
  token TEXT NOT NULL UNIQUE,
  active INTEGER NOT NULL DEFAULT 1,
  last_seen TIMESTAMP,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE settings (
  key TEXT PRIMARY KEY,
  value TEXT NOT NULL
);

CREATE INDEX idx_att_token ON attendees(token);
CREATE INDEX idx_att_reg_id ON attendees(reg_id);
CREATE INDEX idx_att_used ON attendees(used);
CREATE INDEX idx_reg_status ON registrations(status);
CREATE INDEX idx_vol_token ON volunteers(token);
