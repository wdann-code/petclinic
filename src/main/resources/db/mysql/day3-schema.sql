-- MySQL 8.4: run manually once after the original PetClinic schema exists.
-- Select the intended database first. This file is not run at application startup.
-- Existing Day 3 tables must not be dropped or recreated to run this file.
-- DDL is not rolled back by ROLLBACK. No seed data is inserted here.

CREATE TABLE schedules (
    id INT UNSIGNED NOT NULL AUTO_INCREMENT,
    vet_id INT UNSIGNED NOT NULL,
    start_time DATETIME NOT NULL,
    end_time DATETIME NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (vet_id) REFERENCES vets(id),
    UNIQUE (vet_id, start_time, end_time),
    CHECK (end_time > start_time)
) ENGINE=InnoDB;

CREATE TABLE appointments (
    id INT UNSIGNED NOT NULL AUTO_INCREMENT,
    pet_id INT UNSIGNED NOT NULL,
    schedule_id INT UNSIGNED NOT NULL,
    status VARCHAR(20) NOT NULL,
    active_schedule_id INT UNSIGNED GENERATED ALWAYS AS (
        CASE WHEN status = 'BOOKED' THEN schedule_id ELSE NULL END
    ) STORED,
    PRIMARY KEY (id),
    FOREIGN KEY (pet_id) REFERENCES pets(id),
    FOREIGN KEY (schedule_id) REFERENCES schedules(id),
    UNIQUE (active_schedule_id),
    CHECK (status IN ('BOOKED', 'COMPLETED', 'CANCELLED'))
) ENGINE=InnoDB;
