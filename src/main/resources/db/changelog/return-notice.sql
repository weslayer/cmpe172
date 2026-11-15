-- Milestone 4 (changeset 005-return-notice): when the return-due agent notified the customer.
-- NULL until a notice is delivered, so each rental gets one notice even though the agent runs every hour.
ALTER TABLE appointments ADD COLUMN return_notice_sent_at TIMESTAMPTZ;
