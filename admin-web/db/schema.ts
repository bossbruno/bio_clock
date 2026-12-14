import { sql } from 'drizzle-orm';
import { index, integer, sqliteTable, text } from 'drizzle-orm/sqlite-core';
export const devices = sqliteTable('devices', {
 id: text('id').primaryKey(), name: text('name').notNull(), location: text('location').notNull(),
 tokenHash: text('token_hash').notNull(), revoked: integer('revoked').notNull().default(0),
 createdAt: text('created_at').notNull(), lastSeen: text('last_seen'),
});
export const workers = sqliteTable('workers', {
 id: text('id').primaryKey(), name: text('name').notNull(),
 profileRevision: integer('profile_revision').notNull().default(0),
 department: text('department').notNull().default(''), location: text('location').notNull().default(''), createdAt: text('created_at').notNull(),
});
export const visits = sqliteTable('visits', {
 id: text('id').primaryKey(), worker: text('worker').notNull(), device: text('device').notNull(),
 arrival: integer('arrival').notNull(), departure: integer('departure'), revision: integer('revision').notNull(),
 autoClockOutMinute: integer('auto_clock_out_minute').notNull().default(0),
 correction: text('correction'),
 clockOutReason: text('clock_out_reason'), autoDeparture: integer('auto_departure'),
 receivedAt: text('received_at').notNull(),
}, table => [
 index('visits_report_arrival').on(sql`COALESCE(json_extract(${table.correction}, '$.arrival'), ${table.arrival})`),
]);
export const syncEvents = sqliteTable('sync_events', {
 id: text('id').primaryKey(), device: text('device').notNull(), digest: text('digest').notNull(), receivedAt: text('received_at').notNull(),
});
export const audit = sqliteTable('audit', {
 id: text('id').primaryKey(), actor: text('actor').notNull(), action: text('action').notNull(), at: text('at').notNull(),
});

export const attendancePolicy = sqliteTable('attendance_policy', {
 id: integer('id').primaryKey(), autoClockOutMinute: integer('auto_clock_out_minute').notNull().default(0),
});
