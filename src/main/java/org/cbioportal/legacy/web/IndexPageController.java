package org.cbioportal.legacy.web;

import static org.cbioportal.legacy.service.FrontendPropertiesServiceImpl.FrontendProperty;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.cbioportal.legacy.model.User;
import org.cbioportal.legacy.persistence.SecurityRepository;
import org.cbioportal.legacy.service.FrontendPropertiesService;
import org.cbioportal.legacy.service.util.MskWholeSlideViewerTokenGenerator;
import org.cbioportal.legacy.web.util.HttpRequestUtils;
import org.json.simple.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.saml2.provider.service.authentication.Saml2AuthenticatedPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
public class IndexPageController {
  private static final Logger log = LoggerFactory.getLogger(IndexPageController.class);

  @Autowired private FrontendPropertiesService frontendPropertiesService;

  @Autowired private HttpRequestUtils requestUtils;

  @Autowired private SecurityRepository securityRepository;

  @Value("${authenticate}")
  private String[] authenticate;

  @Value("${saml.idp.metadata.entityid:not_defined_in_portalproperties}")
  private String samlIdpEntityId;

  @Value("${msk.whole.slide.viewer.secret.key:}")
  private String wholeSlideViewerKey;

  private final ObjectMapper mapper = new ObjectMapper();

  private Map<String, Object> getFrontendProperties(
      HttpServletRequest request, Authentication authentication) {
    String baseUrl = requestUtils.getBaseUrl(request);
    Map<String, Object> properties = new HashMap<>();

    Map<String, String> originalProperties = frontendPropertiesService.getFrontendProperties();

    for (Map.Entry<String, String> entry : originalProperties.entrySet()) {
      String value = entry.getValue();
      if (value != null && (value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false"))) {
        properties.put(entry.getKey(), Boolean.valueOf(value));
      } else {
        properties.put(entry.getKey(), value);
      }
    }
    properties.put("base_url", baseUrl);
    properties.put(
        "user_email_address", authentication != null ? authentication.getName() : "anonymousUser");
    properties.put(
        "user_display_name", authentication != null ? authentication.getName() : "anonymousUser");
    properties.put("user_full_name", getUserFullName(authentication));
    // Set MSK slide viewer token at runtime
    properties.put(
        "mskWholeSlideViewerToken",
        getMskWholeSlideViewerToken(wholeSlideViewerKey, authentication));
    return properties;
  }

  /** Returns the NAME column of the logged-in user's row in the users table, or null. */
  private String getUserFullName(Authentication authentication) {
    if (authentication == null || !authentication.isAuthenticated()) {
      return null;
    }
    // SAML logins are matched to the users table by the "username" assertion attribute, which can
    // differ from the NameID returned by authentication.getName().
    String username = authentication.getName();
    if (authentication.getPrincipal() instanceof Saml2AuthenticatedPrincipal principal) {
      String samlUsername = principal.getFirstAttribute("username");
      if (samlUsername != null) {
        username = samlUsername;
      }
    }
    try {
      User user = securityRepository.getPortalUser(username);
      return user != null ? user.getName() : null;
    } catch (Exception e) {
      log.warn("Could not look up full name for user {}", username, e);
      return null;
    }
  }

  private String getMskWholeSlideViewerToken(String secretKey, Authentication authentication) {
    // this token is for the msk portal
    // the token is generated based on users' timestamp to let the slide viewer know whether the
    // token is expired and then decide whether to allow the user to login the viewer
    // every time when we refresh the page or goto the new page, a new token should be generated
    if (secretKey != null) secretKey = secretKey.trim();
    String timeStamp = String.valueOf(System.currentTimeMillis());

    if (authentication != null
        && authentication.isAuthenticated()
        && secretKey != null
        && !secretKey.isEmpty()) {
      return "{ \"token\":\""
          + MskWholeSlideViewerTokenGenerator.generateTokenByHmacSHA256(
              authentication.getName(), secretKey, timeStamp)
          + "\", \"time\":\""
          + timeStamp
          + "\"}";
    } else {
      return null;
    }
  }

  @RequestMapping({"/", "/index", "/index.html", "/study/summary", "/results"})
  public String showIndexPage(
      HttpServletRequest request, Authentication authentication, Model model)
      throws JsonProcessingException {

    SimpleModule simpleModule = new SimpleModule();
    simpleModule.addSerializer(String.class, new CustomFrontendPropertiesSerializer());
    mapper.registerModule(simpleModule);

    String baseUrl = requestUtils.getBaseUrl(request);
    JSONObject postData = requestUtils.getPostData(request);

    model.addAttribute(
        "propertiesJson",
        mapper.writeValueAsString(getFrontendProperties(request, authentication)));
    model.addAttribute(
        "frontendUrl", frontendPropertiesService.getFrontendProperty(FrontendProperty.frontendUrl));
    model.addAttribute("baseUrl", baseUrl);
    model.addAttribute("contextPath", request.getContextPath());
    model.addAttribute(
        "appVersion", frontendPropertiesService.getFrontendProperty(FrontendProperty.app_version));
    model.addAttribute("postData", postData.isEmpty() ? "undefined" : postData);
    model.addAttribute(
        "googleTagManagerId",
        frontendPropertiesService.getFrontendProperty(FrontendProperty.google_tag_manager_id));

    return "index";
  }

  @GetMapping("/config_service")
  public ResponseEntity<?> getConfigService(
      HttpServletRequest request, Authentication authentication) {
    return ResponseEntity.ok(getFrontendProperties(request, authentication));
  }

  public FrontendPropertiesService getFrontendPropertiesService() {
    return frontendPropertiesService;
  }

  public static class CustomFrontendPropertiesSerializer extends JsonSerializer<String> {
    @Override
    public void serialize(
        String value, JsonGenerator jsonGenerator, SerializerProvider serializerProvider)
        throws IOException {
      if ("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase((value))) {
        jsonGenerator.writeBoolean("true".equalsIgnoreCase(value));
      } else if (value != null) {
        jsonGenerator.writeString(value);
      } else {
        jsonGenerator.writeNull();
      }
    }
  }
}
