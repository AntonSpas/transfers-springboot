package io.moneyflow.account.config;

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
                        .title("account-service API")
                        .version("v1")
                        .description("Пользователи, счета, пополнения и история операций. Чтобы вызывать защищённые методы: "
                                + "получите accessToken через /auth/register или /auth/login, нажмите Authorize "
                                + "и вставьте его (без слова Bearer). Токен живёт 15 минут."))
                .components(new Components().addSecuritySchemes(BEARER_SCHEME, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")));
    }
}
