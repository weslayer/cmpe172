package com.cmpe172.rental.dto;

// One return reminder the return-due agent wrote and delivered.
public record ReturnNoticeDto(long appointmentId, String message) {
}
