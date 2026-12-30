-- Treat a restaurant's case-insensitive name, city and street address as its business identity.
-- Existing duplicate identities cause this forward-only migration to fail without changing rows.
ALTER TABLE restaurants
    ADD CONSTRAINT uk_restaurants_business_identity UNIQUE (name, city, address_line);
