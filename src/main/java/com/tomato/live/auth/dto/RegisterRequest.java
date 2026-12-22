package com.tomato.live.auth.dto;

import com.tomato.live.auth.model.Role;
import com.tomato.live.auth.validation.StrongPassword;
import com.tomato.live.common.model.LatLng;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Self-registration. ADMIN cannot register (it is seeded). RESTAURANT needs {@code name} and
 * {@code location}; RIDER may set {@code capacity} (default 2).
 */
@RegisterRequest.RestaurantDetails
public record RegisterRequest(
        @NotBlank @Email @Size(max = MAX_EMAIL_LENGTH) String email,
        @NotBlank @StrongPassword String password,
        @NotBlank @Pattern(regexp = "CUSTOMER|RESTAURANT|RIDER", message = "must be CUSTOMER, RESTAURANT or RIDER")
        String role,
        @Size(max = MAX_NAME_LENGTH) String name,
        @Valid LatLng location,
        @Min(1) @Max(MAX_CAPACITY) Integer capacity) {

    public static final int MAX_EMAIL_LENGTH = 254;
    static final int MAX_NAME_LENGTH = 120;
    static final int MAX_CAPACITY = 10;
    static final int DEFAULT_CAPACITY = 2;

    public Role parsedRole() {
        return Role.valueOf(role);
    }

    public int riderCapacity() {
        return capacity == null ? DEFAULT_CAPACITY : capacity;
    }

    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = RestaurantDetailsValidator.class)
    @interface RestaurantDetails {
        String message() default "is required for a restaurant";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    /** Reports each missing restaurant field against that field, so it shows up in {@code errors[].field}. */
    static class RestaurantDetailsValidator implements ConstraintValidator<RestaurantDetails, RegisterRequest> {
        @Override
        public boolean isValid(RegisterRequest request, ConstraintValidatorContext context) {
            if (request == null || !"RESTAURANT".equals(request.role())) {
                return true;
            }
            boolean valid = true;
            context.disableDefaultConstraintViolation();
            if (request.name() == null || request.name().isBlank()) {
                missing(context, "name");
                valid = false;
            }
            if (request.location() == null) {
                missing(context, "location");
                valid = false;
            }
            return valid;
        }

        private static void missing(ConstraintValidatorContext context, String field) {
            context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
                    .addPropertyNode(field)
                    .addConstraintViolation();
        }
    }
}
