ALTER TABLE public.users
    DROP CONSTRAINT users_otp_purpose_check,
    ADD CONSTRAINT users_otp_purpose_check
        CHECK (otp_purpose IN ('REGISTER', 'FORGOT_PASSWORD', 'CHANGE_PASSWORD'));
