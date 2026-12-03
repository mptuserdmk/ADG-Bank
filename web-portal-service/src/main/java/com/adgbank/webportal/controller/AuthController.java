package com.adgbank.webportal.controller;

import com.adgbank.common.dto.AuthResponse;
import com.adgbank.common.dto.LoginRequest;
import com.adgbank.common.dto.RegisterRequest;
import com.adgbank.webportal.client.UserClient;
import com.adgbank.webportal.config.AuthInterceptor;
import feign.FeignException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AuthController {

    private final UserClient userClient;

    public AuthController(UserClient userClient) {
        this.userClient = userClient;
    }

    @GetMapping("/login")
    public String loginPage(
            @SessionAttribute(name = AuthInterceptor.SESSION_USER_ATTRIBUTE, required = false) AuthResponse user,
            Model model, RedirectAttributes redirect) {
        if (user != null) {
            return "redirect:/dashboard";
        }
        model.addAttribute("loginRequest", new LoginRequest(null, null));
        return "auth/login";
    }

    @PostMapping("/login")
    public String login(@Valid @ModelAttribute("loginRequest") LoginRequest credentials, BindingResult errors,
                        HttpServletRequest request, Model model, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            model.addAttribute("errorMessage", "Enter your username or email and password.");
            return "auth/login";
        }
        try {
            AuthResponse user = userClient.login(credentials);
            if (user != null) {
                return startSession(request, user);
            }
        } catch (FeignException exception) {
            if (exception.status() == 401 || exception.status() == 403) {
                model.addAttribute("errorMessage", "Invalid username or password.");
                return "auth/login";
            }
        }
        model.addAttribute("errorMessage", "Sign-in is unavailable. Please try again.");
        return "auth/login";
    }

    @GetMapping("/register")
    public String registerPage(
            @SessionAttribute(name = AuthInterceptor.SESSION_USER_ATTRIBUTE, required = false) AuthResponse user,
            Model model, RedirectAttributes redirect) {
        if (user != null) {
            return "redirect:/dashboard";
        }
        model.addAttribute("registerRequest", new RegisterRequest(null, null, null, null));
        return "auth/register";
    }

    @PostMapping("/register")
    public String register(@Valid @ModelAttribute("registerRequest") RegisterRequest registration,
                           BindingResult errors, HttpServletRequest request, Model model, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            model.addAttribute("errorMessage", "Check the registration details and try again.");
            return "auth/register";
        }
        try {
            AuthResponse user = userClient.register(registration);
            if (user != null) {
                return startSession(request, user);
            }
        } catch (FeignException exception) {
            if (exception.status() == 409) {
                model.addAttribute("errorMessage", "That username or email is already in use.");
                return "auth/register";
            }
        }
        model.addAttribute("errorMessage", "Registration is unavailable. Please try again.");
        return "auth/register";
    }

    @PostMapping("/logout")
    public String logout(HttpSession session, RedirectAttributes redirect) {
        session.invalidate();
        return "redirect:/login";
    }

    private String startSession(HttpServletRequest request, AuthResponse user) {
        HttpSession previousSession = request.getSession(false);
        if (previousSession != null) {
            previousSession.invalidate();
        }
        request.getSession().setAttribute(AuthInterceptor.SESSION_USER_ATTRIBUTE, user);
        return "redirect:/dashboard";
    }
}
