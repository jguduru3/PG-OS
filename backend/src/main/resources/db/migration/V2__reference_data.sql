-- Festival calendar. Movable festivals must be confirmed each year by an admin
-- (PUT /api/admin/festivals); dates below are the commonly published ones.
INSERT INTO festivals (code, name, on_date) VALUES
 ('NEW_YEAR',  'New Year',  DATE '2027-01-01'),
 ('NEW_YEAR',  'New Year',  DATE '2028-01-01'),
 ('SANKRANTI', 'Sankranti', DATE '2027-01-14'),
 ('SANKRANTI', 'Sankranti', DATE '2028-01-15'),
 ('CHRISTMAS', 'Christmas', DATE '2026-12-25'),
 ('CHRISTMAS', 'Christmas', DATE '2027-12-25'),
 ('DIWALI',    'Diwali',    DATE '2026-11-08'),
 ('DIWALI',    'Diwali',    DATE '2027-10-29');
