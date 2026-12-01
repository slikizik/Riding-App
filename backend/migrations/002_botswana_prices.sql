-- Starting prices for Gaborone, in thebe (P1.00 = 100). PLACEHOLDERS: compare with local
-- taxi and ride-hailing fares and set real ones with PUT /v1/admin/fare-configs/:class.
UPDATE fare_configs SET base_fare = 1000, per_km = 500, per_minute = 50, minimum_fare = 2500, booking_fee = 200, updated_at = now()
  WHERE vehicle_class = 'economy';
UPDATE fare_configs SET base_fare = 1500, per_km = 700, per_minute = 70, minimum_fare = 3500, booking_fee = 200, updated_at = now()
  WHERE vehicle_class = 'comfort';
UPDATE fare_configs SET base_fare = 2000, per_km = 900, per_minute = 90, minimum_fare = 4500, booking_fee = 200, updated_at = now()
  WHERE vehicle_class = 'xl';
