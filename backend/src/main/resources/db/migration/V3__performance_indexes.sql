-- Added after stress round 1 (see stress/REPORT.md): every screen filters by property,
-- so these indexes lead with property_id.

-- Requests list/count by property and status (was a sequential scan: 5 ms mean, 230 ms max)
CREATE INDEX IF NOT EXISTS idx_requests_property_status ON service_requests (property_id, status, created_at DESC);

-- Overdue lists and unpaid ageing: only open invoices, by property and due date
CREATE INDEX IF NOT EXISTS idx_invoices_open_property ON invoices (property_id, due_date) WHERE status <> 'PAID';
DROP INDEX IF EXISTS idx_invoices_open;

-- Payments by status inside a property's invoices (collection rate, profit)
CREATE INDEX IF NOT EXISTS idx_payments_invoice_status ON payments (invoice_id, status) INCLUDE (amount, confirmed_at);

-- Expenses by property/category/month (by-category, insights)
CREATE INDEX IF NOT EXISTS idx_expenses_prop_date_cat ON expenses (property_id, spent_on, category) INCLUDE (amount);
