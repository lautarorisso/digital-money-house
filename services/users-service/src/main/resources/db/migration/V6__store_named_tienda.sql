-- The store is now called Tienda. Its user and alias follow the visible name. The merchant code and Keycloak client
-- stay "mostrador" (technical identifiers). The next demo admin login creates the Keycloak identity for the new email
-- and moves the account to it.
UPDATE users
SET nombre = 'Tienda', apellido = 'Online', email = 'tienda@tienda.local'
WHERE email = 'tienda@mostrador.local'
  AND NOT EXISTS (SELECT 1 FROM (SELECT id FROM users WHERE email = 'tienda@tienda.local') taken);

UPDATE accounts
SET alias = 'tienda.online.demo'
WHERE alias = 'mostrador.tienda.online'
  AND NOT EXISTS (SELECT 1 FROM (SELECT id FROM accounts WHERE alias = 'tienda.online.demo') taken);
