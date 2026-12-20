ALTER TABLE policy.policy ADD COLUMN contract_number varchar(13) UNIQUE
    CHECK (contract_number ~ '^[A-Z]{2}-[0-9]{2}-[0-9]{7}$' AND right(contract_number, 7) <> '0000000');

CREATE TABLE policy.contract_counter (
    prefix varchar(5) PRIMARY KEY,
    last_serial integer NOT NULL CHECK (last_serial BETWEEN 1 AND 9999999)
);
