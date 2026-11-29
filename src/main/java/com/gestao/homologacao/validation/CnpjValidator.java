package com.gestao.homologacao.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.util.regex.Pattern;

/**
 * Cálculo oficial (Receita Federal, CNPJ alfanumérico da IN RFB 2.229/2024): módulo 11 em que cada
 * caractere vale o seu código ASCII menos 48 ('0' = 0, '9' = 9, 'A' = 17, 'Z' = 42), com pesos de 2 a 9
 * distribuídos da direita para a esquerda. Resto 0 ou 1 resulta em dígito 0; nos demais casos, 11 - resto.
 * Para CNPJs somente numéricos o resultado é o mesmo do cálculo tradicional.
 * <p>
 * Fontes:
 * <ul>
 * <li>https://www.gov.br/receitafederal/pt-br/centrais-de-conteudo/publicacoes/perguntas-e-respostas/cnpj/cnpj-alfanumerico.pdf (pergunta 14)</li>
 * <li>https://serpro.gov.br/menu/noticias/videos/calculodvcnpjalfanaumerico.pdf</li>
 * </ul>
 */
public class CnpjValidator implements ConstraintValidator<Cnpj, String> {

    private static final Pattern FORMATO = Pattern.compile("[0-9A-Z]{12}[0-9]{2}");

    @Override
    public boolean isValid(String cnpj, ConstraintValidatorContext context) {
        if (cnpj == null) {
            return true;
        }
        if (!FORMATO.matcher(cnpj).matches() || cnpj.chars().distinct().count() == 1) {
            return false;
        }
        return digito(cnpj, 12) == cnpj.charAt(12) - '0'
                && digito(cnpj, 13) == cnpj.charAt(13) - '0';
    }

    private int digito(String cnpj, int tamanho) {
        int soma = 0;
        int peso = 2;
        for (int i = tamanho - 1; i >= 0; i--) {
            soma += (cnpj.charAt(i) - '0') * peso;
            peso = peso == 9 ? 2 : peso + 1;
        }
        int resto = soma % 11;
        return resto < 2 ? 0 : 11 - resto;
    }
}
