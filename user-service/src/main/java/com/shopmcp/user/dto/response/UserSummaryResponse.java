package com.shopmcp.user.dto.response;

import com.shopmcp.user.entity.UserStatus;
import java.util.List;

public record UserSummaryResponse(String id, String email, String firstName, String lastName, String phone,
                                  UserStatus status, List<String> roles) {
}
