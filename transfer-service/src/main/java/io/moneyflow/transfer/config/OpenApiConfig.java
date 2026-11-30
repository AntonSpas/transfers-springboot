package io.moneyflow.transfer.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Общая часть описания OpenAPI: заголовок и схема авторизации. Требование токена указано на самих
 * контроллерах ({@code @SecurityRequirement}), чтобы открытые эндпоинты не выглядели защищёнными.
 */
@Configuration
public class OpenApiConfig {

    /** Имя схемы авторизации, на которое ссылаются контроллеры. */
    public static final String BEARER_SCHEME = "bearerAuth";

    @Bean
    OpenAPI openApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("transfer-service API")
                        .version("v1")
                        .description("Переводы между счетами. Токен выдаёт account-service (локально "
                                + "http://localhost:8081/swagger-ui.html): получите там accessToken, нажмите здесь "
                                + "Authorize и вставьте его (без слова Bearer)."))
                .components(new Components().addSecuritySchemes(BEARER_SCHEME, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")));
    }
}
