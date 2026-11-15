/**
 * AI agents (Spring AI + Gemini). Application-layer orchestration only: tools wrap the existing services, and every
 * write goes through {@code BookingService}, so the agents keep the double-booking guard and role checks.
 */
package com.cmpe172.rental.agent;
