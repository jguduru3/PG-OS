-- Load-test dataset for PG Control.
-- Usage (schema must already exist: start the app once so Flyway runs):
--   psql -v orgs=300 -v pinhash='<bcrypt of 4826>' -f stress/sql/seed.sql
-- Shape per org: 2 properties x 10 rooms x 3 beds = 60 beds/property, ~85% occupied,
-- 6 months of invoices (older months paid, current month ~55% paid), expenses,
-- food purchases, requests, meal skips, audit rows.
-- Logins: owner mobile 9<org id padded to 9>, caretaker 8<org id padded>, PIN 4826.
-- Tenant magic-link token: 'loadtest-tenant-token-<tenant id>'.

\set ON_ERROR_STOP on
\timing on
SET synchronous_commit = off;

BEGIN;

INSERT INTO organizations (id, name, brand_name, language, brand_color, upi_id, whatsapp_number, landlord_name, landlord_pan)
SELECT g, 'Load PG ' || g, 'Load PG ' || g, (ARRAY['en','te','hi'])[1 + g % 3], '#0E7C66', 'loadpg' || g || '@okhdfc',
       '7' || lpad(g::text, 9, '0'), 'Owner ' || g, 'ABCDE' || lpad((g % 10000)::text, 4, '0') || 'F'
FROM generate_series(1000, 999 + :orgs) g;

INSERT INTO properties (org_id, name, address)
SELECT o.id, o.name || ' - Branch ' || b, 'Street ' || b || ', Hyderabad'
FROM organizations o CROSS JOIN generate_series(1, 2) b WHERE o.id >= 1000;

INSERT INTO staff (org_id, name, mobile, role, pin_hash)
SELECT id, 'Owner ' || id, '9' || lpad(id::text, 9, '0'), 'OWNER', :'pinhash' FROM organizations WHERE id >= 1000;

INSERT INTO staff (org_id, name, mobile, role, pin_hash)
SELECT id, 'Caretaker ' || id, '8' || lpad(id::text, 9, '0'), 'CARETAKER', :'pinhash' FROM organizations WHERE id >= 1000;

INSERT INTO staff_properties (staff_id, property_id)
SELECT s.id, (SELECT min(p.id) FROM properties p WHERE p.org_id = s.org_id)
FROM staff s WHERE s.role = 'CARETAKER' AND s.org_id >= 1000;

INSERT INTO rooms (property_id, name, floor)
SELECT p.id, (100 * ((r - 1) / 5 + 1) + (r - 1) % 5 + 1)::text, ((r - 1) / 5 + 1)::text
FROM properties p CROSS JOIN generate_series(1, 10) r WHERE p.org_id >= 1000;

INSERT INTO beds (room_id, property_id, label, monthly_rent)
SELECT r.id, r.property_id, chr(64 + b), (ARRAY[7500, 8500, 9500, 12000])[1 + (r.id + b) % 4]
FROM rooms r JOIN properties p ON p.id = r.property_id CROSS JOIN generate_series(1, 3) b WHERE p.org_id >= 1000;

-- ~85% occupancy; ~5% of tenants on notice
INSERT INTO tenants (org_id, property_id, bed_id, name, phone, language, date_of_birth, move_in_date, notice_date, move_out_date,
                     status, monthly_rent, deposit_amount, meals_enabled, id_verified, app_token_hash)
SELECT p.org_id, b.property_id, b.id,
       (ARRAY['Ravi','Anita','Suresh','Lakshmi','Arjun','Priya','Kiran','Divya','Rahul','Sneha'])[1 + b.id % 10] || ' ' ||
       (ARRAY['Kumar','Sharma','Reddy','Rao','Naidu','Verma','Patel','Gupta'])[1 + (b.id / 10) % 8],
       (6 + b.id % 4)::text || lpad((b.id % 1000000000)::text, 9, '0'),
       (ARRAY['en','te','hi'])[1 + b.id % 3],
       DATE '1995-01-01' + (b.id % 3650)::int,
       (date_trunc('month', current_date) - interval '6 months')::date + (b.id % 20)::int,
       CASE WHEN b.id % 20 = 0 THEN current_date - 3 END,
       CASE WHEN b.id % 20 = 0 THEN current_date + 25 END,
       CASE WHEN b.id % 20 = 0 THEN 'NOTICE' ELSE 'ACTIVE' END,
       b.monthly_rent, b.monthly_rent * 1.5, b.id % 7 <> 0, b.id % 3 <> 0,
       encode(sha256(convert_to('loadtest-tenant-token-' || b.id, 'UTF8')), 'hex')
FROM beds b JOIN properties p ON p.id = b.property_id
WHERE p.org_id >= 1000 AND abs(hashtext(b.id::text)) % 100 < 85;  -- pseudo-random, so every org gets ~85%

-- tenant tokens use the tenant id (bed id was a placeholder above)
UPDATE tenants SET app_token_hash = encode(sha256(convert_to('loadtest-tenant-token-' || id, 'UTF8')), 'hex') WHERE org_id >= 1000;

-- 6 months of invoices
INSERT INTO invoices (org_id, property_id, tenant_id, period, amount, paid_amount, due_date, status, paid_at)
SELECT t.org_id, t.property_id, t.id, m.period, t.monthly_rent,
       CASE WHEN m.period < date_trunc('month', current_date) OR t.id % 100 < 55 THEN t.monthly_rent ELSE 0 END,
       m.period + 4,
       CASE WHEN m.period < date_trunc('month', current_date) OR t.id % 100 < 55 THEN 'PAID' ELSE 'UNPAID' END,
       CASE WHEN m.period < date_trunc('month', current_date) OR t.id % 100 < 55
            THEN (m.period + (t.id % 9) * interval '1 day' + interval '10 hours') END
FROM tenants t
CROSS JOIN LATERAL (SELECT generate_series(date_trunc('month', current_date) - interval '5 months',
                                           date_trunc('month', current_date), interval '1 month')::date AS period) m
WHERE t.org_id >= 1000 AND m.period >= date_trunc('month', t.move_in_date);

INSERT INTO payments (org_id, invoice_id, tenant_id, amount, method, status, confirmed_at, recorded_by)
SELECT i.org_id, i.id, i.tenant_id, i.amount, CASE WHEN i.id % 3 = 0 THEN 'CASH' ELSE 'UPI' END, 'CONFIRMED', i.paid_at,
       (SELECT s.id FROM staff s WHERE s.org_id = i.org_id AND s.role = 'OWNER')
FROM invoices i WHERE i.org_id >= 1000 AND i.status = 'PAID';

-- receipts numbered per org per financial year, in payment order
INSERT INTO receipts (org_id, payment_id, tenant_id, fy, seq, receipt_no, amount, issued_at)
SELECT org_id, id, tenant_id, fy, seq, 'RCPT/' || fy || '/' || lpad(seq::text, 5, '0'), amount, confirmed_at
FROM (
  SELECT p.*, fy, row_number() OVER (PARTITION BY p.org_id, fy ORDER BY p.confirmed_at, p.id) AS seq
  FROM payments p
  CROSS JOIN LATERAL (SELECT CASE WHEN EXTRACT(MONTH FROM p.confirmed_at) >= 4
                         THEN EXTRACT(YEAR FROM p.confirmed_at)::int ELSE EXTRACT(YEAR FROM p.confirmed_at)::int - 1 END AS sy) y
  CROSS JOIN LATERAL (SELECT y.sy || '-' || lpad(((y.sy + 1) % 100)::text, 2, '0') AS fy) f
  WHERE p.org_id >= 1000
) x;

INSERT INTO receipt_sequences (org_id, fy, last_value)
SELECT org_id, fy, max(seq) FROM receipts WHERE org_id >= 1000 GROUP BY org_id, fy;

-- expenses: 4 categories per property per month
INSERT INTO expenses (org_id, property_id, category, details, amount, spent_on, recorded_by)
SELECT p.org_id, p.id, c.cat, c.cat || ' for month', c.amt, m.d + c.day,
       (SELECT s.id FROM staff s WHERE s.org_id = p.org_id AND s.role = 'OWNER')
FROM properties p
CROSS JOIN (SELECT generate_series(date_trunc('month', current_date) - interval '5 months', date_trunc('month', current_date), interval '1 month')::date d) m
CROSS JOIN (VALUES ('LEASE', 150000, 0), ('ELECTRICITY', 22000, 6), ('SALARY', 45000, 0), ('INTERNET', 3000, 2)) c(cat, amt, day)
WHERE p.org_id >= 1000 AND m.d + c.day <= current_date;

INSERT INTO food_purchases (property_id, purchase_date, item, amount, recorded_by)
SELECT p.id, d::date, 'Groceries', 4000 + (p.id % 7) * 250,
       (SELECT s.id FROM staff s WHERE s.org_id = p.org_id AND s.role = 'OWNER')
FROM properties p CROSS JOIN generate_series(current_date - 60, current_date, interval '3 days') d WHERE p.org_id >= 1000;

INSERT INTO menus (property_id, day_of_week, breakfast, lunch, dinner)
SELECT p.id, d, 'Idli, dosa', 'Rice, dal, curry', 'Chapati, sabzi' FROM properties p CROSS JOIN generate_series(1, 7) d WHERE p.org_id >= 1000;

INSERT INTO meal_skips (tenant_id, meal_date, meal)
SELECT t.id, current_date - (t.id % 30)::int, (ARRAY['BREAKFAST','LUNCH','DINNER'])[1 + t.id % 3]
FROM tenants t WHERE t.org_id >= 1000 AND t.meals_enabled AND t.id % 4 = 0;

INSERT INTO service_requests (org_id, property_id, tenant_id, category, description, status, created_at)
SELECT t.org_id, t.property_id, t.id, (ARRAY['WATER','ELECTRICITY','WIFI','CLEANING','FOOD','OTHER'])[1 + t.id % 6],
       'Load test request', (ARRAY['OPEN','IN_PROGRESS','DONE','DONE'])[1 + t.id % 4], now() - (t.id % 60) * interval '1 day'
FROM tenants t WHERE t.org_id >= 1000 AND t.id % 5 = 0;

INSERT INTO org_festivals (org_id, code, enabled)
SELECT o.id, f.code, TRUE FROM organizations o CROSS JOIN (SELECT DISTINCT code FROM festivals) f WHERE o.id >= 1000;

INSERT INTO audit_log (org_id, actor_type, actor_id, action, entity, entity_id, at)
SELECT i.org_id, 'STAFF', NULL, 'PAYMENT_MARKED_PAID', 'payment', i.id, i.paid_at FROM invoices i WHERE i.org_id >= 1000 AND i.status = 'PAID';

COMMIT;

SELECT setval('organizations_id_seq', (SELECT max(id) FROM organizations));
ANALYZE;

SELECT 'orgs' AS t, count(*) FROM organizations WHERE id >= 1000
UNION ALL SELECT 'properties', count(*) FROM properties WHERE org_id >= 1000
UNION ALL SELECT 'beds', count(*) FROM beds
UNION ALL SELECT 'tenants', count(*) FROM tenants WHERE org_id >= 1000
UNION ALL SELECT 'invoices', count(*) FROM invoices WHERE org_id >= 1000
UNION ALL SELECT 'unpaid_invoices', count(*) FROM invoices WHERE org_id >= 1000 AND status = 'UNPAID'
UNION ALL SELECT 'payments', count(*) FROM payments WHERE org_id >= 1000
UNION ALL SELECT 'receipts', count(*) FROM receipts WHERE org_id >= 1000
UNION ALL SELECT 'expenses', count(*) FROM expenses WHERE org_id >= 1000
UNION ALL SELECT 'requests', count(*) FROM service_requests WHERE org_id >= 1000
UNION ALL SELECT 'audit_log', count(*) FROM audit_log;
