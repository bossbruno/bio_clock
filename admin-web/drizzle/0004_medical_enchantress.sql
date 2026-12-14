CREATE TABLE `attendance_policy` (
	`id` integer PRIMARY KEY NOT NULL,
	`auto_clock_out_minute` integer DEFAULT 0 NOT NULL
);
--> statement-breakpoint
ALTER TABLE `visits` ADD `auto_clock_out_minute` integer DEFAULT 0 NOT NULL;